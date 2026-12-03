#!/usr/bin/env perl
use strict;
use warnings;
use JSON::PP;
use DBI;
use Time::Local qw(timegm);
use Time::HiRes qw(usleep);
umask 0077;

# SSH ForceCommand 已固定为 tiny-checkpoint-v1。业务只接受平台域和固定快照表，
# 不接收 SQL、脚本、文件路径或数据库凭证作为任务参数。每次请求仅推进一批。
die "Command denied\n" unless ($ENV{SSH_ORIGINAL_COMMAND} // '') eq 'tiny-checkpoint-v1';
my $json=JSON::PP->new->canonical;
my $input='';
while(length($input)<=16384){my $n=read(STDIN,my $part,16385-length($input));die "Read failed\n" unless defined $n;last unless $n;$input.=$part;}
die "Request too large\n" if length($input)>16384;
my $request=eval{$json->decode($input)};
die "Invalid request\n" unless ref($request) eq 'HASH';
open(my $config,'<','/run/export/config.json') or die "Runner configuration unavailable\n";
my $settings=$json->decode(do{local $/;<$config>});close($config);
my $database=$settings->{EXAMPLE_DB_NAME}//'';
my $host=$settings->{EXAMPLE_DB_HOST}//'';
my $user=$settings->{EXAMPLE_DB_USER}//'';
my $password=$settings->{EXAMPLE_DB_PASSWORD}//'';
die "Invalid isolated database configuration\n" unless $database =~ /^(?:tiny_scheduling_example|tp_example_[a-z0-9]{8,32})$/
    && $host =~ /^[a-zA-Z0-9.-]+$/ && $user =~ /^[a-zA-Z_][a-zA-Z0-9_]{0,63}$/
    && lc($user) ne 'root' && length($password) && !defined($settings->{EXAMPLE_TENANT_ID});
my $delay=$settings->{EXAMPLE_CHECKPOINT_DELAY_MS}//0;
die "Invalid checkpoint delay\n" unless $delay =~ /^(?:0|[1-9][0-9]{0,3})$/ && $delay<=5000;
my $db=DBI->connect("DBI:mysql:database=$database;host=$host;port=3306",$user,$password,
    {RaiseError=>1,PrintError=>0,AutoCommit=>1,mysql_enable_utf8mb4=>1}) or die "Business store unavailable\n";
my $output;
eval {
    $output=exists($request->{operation})?control($request):execution($request);
    1;
} or do {
    eval{$db->rollback unless $db->{AutoCommit};};
    die "Checkpoint operation unconfirmed\n";
};
print $json->encode($output),"\n";
$db->disconnect;

sub identity {
    my ($instance,$attempt)=@_;
    die "Invalid identity\n" unless defined($instance)&&defined($attempt)
        && $instance =~ /^[1-9][0-9]{0,15}$/ && $attempt =~ /^[1-9][0-9]{0,8}$/;
    return "checkpoint_${instance}_${attempt}";
}
sub digest {
    my ($value)=@_;
    die "Invalid input digest\n" unless defined($value)&&$value =~ /^[a-f0-9]{64}$/;
    return $value;
}
sub binding {
    my ($key)=@_;
    my $row=$db->selectrow_hashref('SELECT * FROM example_remote_job WHERE tenant_id IS NULL AND job_key=?',undef,$key);
    die "Unknown checkpoint\n" unless $row;
    my $request=$json->decode($row->{request_json});
    die "Incorrect business operation\n" unless ($request->{operation}//'') eq 'CHECKPOINT_EXPORT_V1';
    return $row;
}
sub state {
    my ($row)=@_;
    my $request=$json->decode($row->{request_json});
    my $result=$json->decode($row->{result_json});
    return {phase=>$row->{phase},epoch=>0+$request->{epoch},watermark=>0+$result->{watermark},
        rows=>0+$result->{rows},amountCent=>0+$result->{amountCent}};
}
sub locked {
    my ($row)=@_;
    my ($sealed)=$db->selectrow_array('SELECT state FROM example_dataset WHERE tenant_id IS NULL AND dataset_key=? FOR UPDATE',undef,$row->{dataset_key});
    die "Dataset not sealed\n" unless ($sealed//'') eq 'SEALED';
    my ($snapshot)=$db->selectrow_array("SELECT state FROM example_export_batch WHERE tenant_id IS NULL AND dataset_key=? AND kind='FULL'",undef,$row->{dataset_key});
    die "Snapshot unavailable\n" unless ($snapshot//'') eq 'SNAPSHOT_READY';
    return $db->selectrow_hashref('SELECT * FROM example_remote_job WHERE tenant_id IS NULL AND dataset_key=? AND job_key=? FOR UPDATE',undef,$row->{dataset_key},$row->{job_key});
}
sub commit_business {
    my ($key,$epoch)=@_;
    my $pre=binding($key);
    $db->begin_work;
    my $row=locked($pre);
    my $before=state($row);
    if($before->{phase} eq 'RUNNING' && $before->{epoch}==$epoch){
        my $source=$db->selectall_arrayref('SELECT business_id,amount_cent,text_value,operation,source_sequence FROM example_full WHERE tenant_id IS NULL AND dataset_key=? AND batch_key=? AND business_id>? ORDER BY business_id LIMIT 10',{Slice=>{}},$row->{dataset_key},$row->{dataset_key},$before->{watermark});
        for my $item (@$source){
            $db->do('INSERT INTO example_export_full (tenant_id,dataset_key,batch_key,business_id,amount_cent,text_value,operation,source_sequence) VALUES(NULL,?,?,?,?,?,?,?)',undef,
                $row->{dataset_key},$key,$item->{business_id},$item->{amount_cent},$item->{text_value},$item->{operation},$item->{source_sequence});
            $before->{watermark}=0+$item->{business_id};$before->{rows}++;$before->{amountCent}+=0+$item->{amount_cent};
        }
        $before->{phase}=@$source?'RUNNING':'SUCCESS';
        $db->do('UPDATE example_remote_job SET phase=?,result_json=? WHERE tenant_id IS NULL AND dataset_key=? AND job_key=?',undef,
            $before->{phase},$json->encode({map {$_=>$before->{$_}} qw(watermark rows amountCent)}),$row->{dataset_key},$key);
    }
    $db->commit;
    return $before;
}
sub observation {
    my ($key,$value)=@_;
    return {phase=>$value->{phase},remoteId=>$key,
        ($value->{phase} eq 'SUCCESS' ? (result=>{map {$_=>$value->{$_}} qw(watermark rows amountCent)}) : ())};
}
sub execution {
    my ($request)=@_;
    die "Invalid execution action\n" unless ($request->{action}//'') =~ /^(submit|query)$/;
    die "Cross-scope execution denied\n" if defined($request->{tenantId});
    my $key=identity($request->{instanceId},$request->{attempt});
    if($request->{action} eq 'submit'){
        die "Invalid submit metadata\n" unless ref($request->{context}) eq 'HASH' && ($request->{context}{executionEpoch}//0)==1
            && !defined($request->{callbackToken}) && ($request->{idempotencyKey}//'') eq "job:$request->{instanceId}:$request->{attempt}";
        my $hash=digest($request->{context}{inputDigest});
        my $params=$request->{parameters};
        die "Invalid business parameters\n" unless ref($params) eq 'HASH' && keys(%$params)==1
            && ($params->{datasetKey}//'') =~ /^e2e_unload_[a-z0-9]{8,40}$/;
        my $dataset=$params->{datasetKey};
        $db->begin_work;
        my ($sealed)=$db->selectrow_array('SELECT state FROM example_dataset WHERE tenant_id IS NULL AND dataset_key=? FOR UPDATE',undef,$dataset);
        die "Dataset not sealed\n" unless ($sealed//'') eq 'SEALED';
        my ($snapshot)=$db->selectrow_array("SELECT state FROM example_export_batch WHERE tenant_id IS NULL AND dataset_key=? AND kind='FULL'",undef,$dataset);
        die "Snapshot unavailable\n" unless ($snapshot//'') eq 'SNAPSHOT_READY';
        $db->do("INSERT INTO example_remote_job (tenant_id,dataset_key,job_key,operation_key,request_hash,phase,request_json,result_json) VALUES(NULL,?,?,?,?,'RUNNING',?,?) ON DUPLICATE KEY UPDATE id=id",undef,
            $dataset,$key,$key,$hash,$json->encode({operation=>'CHECKPOINT_EXPORT_V1',epoch=>1}),$json->encode({watermark=>0,rows=>0,amountCent=>0}));
        my $row=locked(binding($key));
        die "Duplicate submit changed input\n" unless $row->{dataset_key} eq $dataset && $row->{request_hash} eq $hash;
        $db->commit;
        return observation($key,state($row)) if $row->{phase} eq 'SUCCESS';
        return {phase=>'ACCEPTED',remoteId=>$key};
    }
    die "Remote identity mismatch\n" unless ($request->{remoteId}//'') eq $key;
    my $row=binding($key);
    if($row->{phase} eq 'RUNNING'){
        usleep($delay*1000) if $delay;
        my $epoch=state($row)->{epoch};
        return observation($key,commit_business($key,$epoch));
    }
    return observation($key,state($row));
}
sub command {
    my ($request)=@_;
    my $command=$request->{command};
    die "Invalid control command\n" unless ref($command) eq 'HASH' && ref($command->{execution}) eq 'HASH'
        && ($command->{commandId}//'') =~ /^[a-f0-9-]{36}$/ && ($command->{reason}//'') ne '';
    my $execution=$command->{execution};
    die "Cross-scope control denied\n" if defined($execution->{tenantId});
    my $key=identity($execution->{instanceId},$execution->{attemptNo});
    die "Invalid execution epoch\n" unless ($execution->{executionEpoch}//'') =~ /^[1-9][0-9]{0,8}$/;
    my $deadline=$command->{deadline}//'';
    die "Invalid control deadline\n" unless $deadline =~ /^(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d):(\d\d)(?:\.\d+)?Z$/;
    my $expiry=timegm($6,$5,$4,$3,$2-1,$1);
    die "Expired control command\n" if $expiry<time;
    return ($key,$execution,$command);
}
sub control_result {
    my ($command,$phase,$checkpoint,$result)=@_;
    my $key=identity($command->{execution}{instanceId},$command->{execution}{attemptNo});
    return {commandId=>$command->{commandId},execution=>$command->{execution},phase=>$phase,
        ($checkpoint ? (checkpoint=>$checkpoint) : ()),
        ($phase eq 'PAUSED'||$phase eq 'RESUMED' ? (confirmationReference=>"$key:$command->{execution}{executionEpoch}") : ()),
        ($result ? (result=>$result) : ())};
}
sub control {
    my ($request)=@_;
    my $operation=$request->{operation}//'';
    die "Invalid control operation\n" unless $operation =~ /^(pause|resume|observeControl)$/;
    my ($key,$execution,$command)=command($request);
    die "Control action mismatch\n" unless ($command->{action}//'') eq
        ($operation eq 'pause' ? 'PAUSE' : $operation eq 'resume' ? 'RESUME' : $command->{action}//'');
    my $row=binding($key);
    if($operation eq 'pause' || $operation eq 'resume'){
        my $resume=$operation eq 'resume';
        if($resume){
            my $checkpoint=$request->{checkpoint};my $context=$request->{resume};
            die "Invalid resume binding\n" unless ref($checkpoint) eq 'HASH' && ref($context) eq 'HASH'
                && ($checkpoint->{schemaVersion}//'') eq 'mysql-export-v1'
                && ($checkpoint->{inputDigest}//'') eq $row->{request_hash}
                && ($checkpoint->{reference}//'') eq "$key:".($execution->{executionEpoch}-1)
                && ($context->{instanceId}//'') eq $execution->{instanceId}
                && ($context->{attempt}//'') eq $execution->{attemptNo}
                && !defined($context->{tenantId}) && ($context->{context}{inputDigest}//'') eq $row->{request_hash}
                && ($context->{context}{executionEpoch}//'') eq $execution->{executionEpoch}
                && ($context->{idempotencyKey}//'') eq "job:$execution->{instanceId}:$execution->{attemptNo}:epoch:$execution->{executionEpoch}"
                && ref($context->{parameters}) eq 'HASH' && keys(%{$context->{parameters}})==0;
        }
        $db->begin_work;
        my $locked=locked($row);my $state=state($locked);
        if($resume){
            die "Unconfirmed pause or stale resume\n" unless ($state->{phase} eq 'PAUSED' && $execution->{executionEpoch}==$state->{epoch}+1)
                || ($state->{phase} eq 'RUNNING' && $execution->{executionEpoch}==$state->{epoch});
            if($state->{phase} eq 'PAUSED'){
                $db->do('UPDATE example_remote_job SET phase=?,request_json=? WHERE tenant_id IS NULL AND dataset_key=? AND job_key=?',undef,
                    'RUNNING',$json->encode({operation=>'CHECKPOINT_EXPORT_V1',epoch=>0+$execution->{executionEpoch}}),$row->{dataset_key},$key);
            }
        }else{
            die "Stale pause epoch\n" unless $execution->{executionEpoch}==$state->{epoch};
            die "Terminal job cannot pause\n" unless $state->{phase} eq 'RUNNING' || $state->{phase} eq 'PAUSED';
            if($state->{phase} eq 'RUNNING'){
                $db->do("UPDATE example_remote_job SET phase='PAUSED' WHERE tenant_id IS NULL AND dataset_key=? AND job_key=?",undef,$row->{dataset_key},$key);
            }
        }
        $db->commit;
        return control_result($command,'RESUMED',undef,undef) if $resume;
        return control_result($command,'PAUSED',{reference=>"$key:$execution->{executionEpoch}",schemaVersion=>'mysql-export-v1',inputDigest=>$row->{request_hash}},undef);
    }
    my $state=state($row);
    if(($command->{action}//'') eq 'PAUSE' && $state->{phase} eq 'PAUSED' && $state->{epoch}==$execution->{executionEpoch}){
        return control_result($command,'PAUSED',{reference=>"$key:$state->{epoch}",schemaVersion=>'mysql-export-v1',inputDigest=>$row->{request_hash}},undef);
    }
    if(($command->{action}//'') eq 'RESUME' && $state->{epoch}==$execution->{executionEpoch} && $state->{phase} =~ /^(RUNNING|SUCCESS)$/){
        return control_result($command,'RESUMED',undef,undef);
    }
    return control_result($command,'IN_PROGRESS',undef,undef);
}
