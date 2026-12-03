#!/usr/bin/env perl
use strict;
use warnings;
use JSON::PP;
use Fcntl qw(:DEFAULT :flock);
use POSIX qw(setsid);
use IO::Handle;
use Digest::SHA qw(sha256_hex);
use MIME::Base64 qw(encode_base64);
umask 0077;
if (($ENV{SSH_ORIGINAL_COMMAND} // '') eq 'tiny-checkpoint-v1') {
    exec('/usr/bin/perl','/opt/tiny-export/checkpoint-runner.pl') or die "Checkpoint runner unavailable\n";
}
die "Command denied\n" unless ($ENV{SSH_ORIGINAL_COMMAND} // '') eq 'tiny-export-v1';
my $json=JSON::PP->new->canonical;
my $input='';
while (length($input) <= 4096) { my $n=read(STDIN,my $part,4097-length($input)); last unless $n; $input.=$part; }
die "Oversized request\n" if length($input)>4096;
my $request=eval { $json->decode($input) };
die "Invalid request\n" unless ref($request) eq 'HASH';
die "Unexpected field\n" if grep { !/^(action|instance|attempt|dataset|kind)$/ } keys %$request;
for (qw(instance attempt)) { die "Invalid identity\n" unless ($request->{$_}//'') =~ /^[1-9][0-9]{0,15}$/; }
die "Unknown action\n" unless ($request->{action}//'') =~ /^(submit|query|artifact)$/;
open(my $config,'<','/run/export/config.json') or die "Runner configuration unavailable\n";
my $settings=$json->decode(do { local $/; <$config> }); close($config);
for (qw(EXAMPLE_DB_NAME EXAMPLE_DB_HOST EXAMPLE_DB_USER EXAMPLE_DB_PASSWORD EXAMPLE_EXPORT_ROOT EXAMPLE_TENANT_ID)) {
    if (exists $settings->{$_}) { $ENV{$_}=$settings->{$_}; } else { delete $ENV{$_}; }
}
my $root='/exports/jobs';
mkdir($root,0700) unless -d $root;
die "Invalid job directory\n" if -l $root || !-d $root;
my $id="ssh_job_$request->{instance}_$request->{attempt}";
sysopen(my $lock,"$root/$id.lock",O_WRONLY|O_CREAT,0600) or die "Job lock unavailable\n";
flock($lock,LOCK_EX) or die "Job lock failed\n";
my $path="$root/$id.json";
my $state;
if (-e $path) {
    open(my $existing,'<',$path) or die "Job state unavailable\n";
    $state=$json->decode(do {local $/; <$existing>}); close($existing);
}
if ($request->{action} eq 'artifact') {
    die "Artifact not ready\n" unless $state && $state->{observation}{phase} eq 'SUCCESS';
    my $result=$state->{observation}{result};
    my $scope=defined($ENV{EXAMPLE_TENANT_ID}) ? 'tenant_'.$ENV{EXAMPLE_TENANT_ID} : 'platform';
    my $artifact=$result->{artifactId}//'';
    die "Invalid artifact identity\n" unless $artifact =~ m{^\Q$scope\E/[0-9]{8}/e2e_unload_[a-z0-9]{8,40}/business_data_(full|increment)\.txt$};
    my $path=$ENV{EXAMPLE_EXPORT_ROOT};
    for my $part (split('/', $artifact)) { $path.='/'.$part; die "Artifact symlink denied\n" if -l $path; }
    my $content=read_artifact($path,8*1024*1024);
    my $manifest=read_artifact($path.'.ok',4096);
    die "Artifact content changed\n" unless sha256_hex($content) eq $result->{sha256} && length($content)==$result->{bytes};
    print $json->encode({phase=>'SUCCESS',remoteId=>$id,result=>{content=>encode_base64($content,''),manifest=>encode_base64($manifest,'')}}),"\n";
    exit;
}
if ($request->{action} eq 'query') {
    print $json->encode($state ? $state->{observation} : {phase=>'UNKNOWN',remoteId=>$id,errorCode=>'SSH_JOB_NOT_FOUND'}),"\n";
    exit;
}
die "Invalid dataset\n" unless ($request->{dataset}//'') =~ /^e2e_unload_[a-z0-9]{8,40}$/;
die "Invalid export kind\n" unless ($request->{kind}//'') =~ /^(INCREMENT|FULL)$/;
my $hash=sha256_hex($json->encode({dataset=>$request->{dataset},kind=>$request->{kind}}));
if ($state) {
    die "Job payload conflict\n" unless $state->{requestHash} eq $hash;
    print $json->encode($state->{observation}),"\n"; exit;
}
$state={requestHash=>$hash,launchCount=>1,observation=>{phase=>'RUNNING',remoteId=>$id}};
persist(); # Before fork: lost launch confirmation remains RUNNING, never automatically restarted.
my $pid=fork();
if (!defined $pid) { $state->{observation}={phase=>'FAILED',remoteId=>$id,errorCode=>'SSH_FORK_FAILED'}; persist(); die "Launch failed\n"; }
if ($pid) { print $json->encode({phase=>'ACCEPTED',remoteId=>$id}),"\n"; close($lock); exit; }
close($lock);
setsid() >= 0 or exit 1;
open(STDIN,'<','/dev/null') or exit 1;
open(STDOUT,'>','/dev/null') or exit 1;
open(STDERR,'>',"$root/$id.log") or exit 1;
my $observation;
eval {
    open(my $process,'-|','/usr/bin/perl','/opt/tiny-export/export-mysql.pl',$request->{dataset},$request->{kind}) or die "Export launch failed\n";
    my $output='';
    while (length($output)<=65536) { my $n=read($process,my $part,65537-length($output)); last unless $n; $output.=$part; }
    my $done=close($process);
    die "Export unconfirmed\n" unless $done && length($output)<=65536;
    my $result=$json->decode($output);
    die "Invalid export result\n" unless ref($result) eq 'HASH' && ($result->{batchId}//'') eq $request->{dataset}
        && ($result->{sha256}//'') =~ /^[a-f0-9]{64}$/ && defined($result->{rows});
    $observation={phase=>'SUCCESS',remoteId=>$id,result=>$result};
    1;
} or do { $observation={phase=>'UNKNOWN',remoteId=>$id,errorCode=>'SSH_EXPORT_UNCONFIRMED'}; };
sysopen($lock,"$root/$id.lock",O_WRONLY) or exit 1;
flock($lock,LOCK_EX) or exit 1;
$state->{observation}=$observation;
persist();
sub persist {
    my $temp="$path.$$";
    sysopen(my $file,$temp,O_WRONLY|O_CREAT|O_EXCL,0600) or die "Cannot stage job state\n";
    print {$file} $json->encode($state) or die "Cannot write job state\n";
    $file->sync or die "Cannot sync job state\n";
    close($file) or die "Cannot close job state\n";
    rename($temp,$path) or die "Cannot commit job state\n";
    open(my $directory,'<',$root) or die "Cannot open job directory\n";
    $directory->sync or die "Cannot sync job directory\n"; close($directory);
}
sub read_artifact {
    my ($path,$maximum)=@_;
    die "Artifact unavailable\n" if -l $path || !-f $path;
    open(my $file,'<',$path) or die "Artifact unavailable\n";
    binmode($file);
    my $content='';
    while (length($content)<=$maximum) { my $n=read($file,my $part,$maximum+1-length($content)); die "Artifact read failed\n" unless defined $n; last unless $n; $content.=$part; }
    close($file);
    die "Artifact exceeds limit\n" if length($content)>$maximum;
    return $content;
}
