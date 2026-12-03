#!/usr/bin/env perl
use strict;
use warnings;
use FindBin;
use lib $FindBin::Bin;
use TinyExportFormat qw(encode_row);
use Encode qw(encode);
use Digest::SHA qw(sha256_hex);
use File::Path qw(make_path);
use Fcntl qw(O_WRONLY O_CREAT O_EXCL);
use IO::Handle;
use JSON::PP;
use Cwd qw(abs_path);
umask 0077;

# Fixed SQL and fixed filesystem root; only dataset/kind are task-supplied.
my ($dataset, $kind) = @ARGV;
die "Usage: export-mysql.pl DATASET INCREMENT|FULL\n" unless @ARGV == 2
    && $dataset =~ /^e2e_unload_[a-z0-9]{8,40}$/ && $kind =~ /^(INCREMENT|FULL)$/;
my $database = $ENV{EXAMPLE_DB_NAME} // '';
die "Dedicated database required\n" unless $database =~ /^(tiny_scheduling_example|tp_example_[a-z0-9]{8,32})$/;
my $host = $ENV{EXAMPLE_DB_HOST} // '';
die "Fixed database host required\n" unless $host =~ /^[a-zA-Z0-9.-]+$/;
my $user = $ENV{EXAMPLE_DB_USER} // '';
die "Dedicated account required\n" unless length($user) && lc($user) ne 'root' && length($ENV{EXAMPLE_DB_PASSWORD} // '');
my $tenant = $ENV{EXAMPLE_TENANT_ID};
die "Invalid configured scope\n" if defined($tenant) && $tenant !~ /^[1-9][0-9]*$/;
my $root = $ENV{EXAMPLE_EXPORT_ROOT} // '';
die "Existing controlled absolute root required\n" unless $root =~ m{^/} && -d $root && !-l $root && abs_path($root) eq $root;
require DBI;
my $db = DBI->connect("DBI:mysql:database=$database;host=$host;port=3306", $user, $ENV{EXAMPLE_DB_PASSWORD},
    {RaiseError=>1, PrintError=>0, AutoCommit=>1, mysql_enable_utf8mb4=>1});
my $scope = defined($tenant) ? "tenant_$tenant" : 'platform';
my $lock = 'tiny_exp_'.substr(sha256_hex(join(':',$database,$scope,$dataset,$kind)),0,48);
my ($owned) = $db->selectrow_array('SELECT GET_LOCK(?,0)',undef,$lock);
die "Export already active\n" unless $owned;
my $suffix = lc($kind);
my $source = $kind eq 'FULL' ? 'example_full' : 'example_increment';
my $target = $kind eq 'FULL' ? 'example_export_full' : 'example_export_increment';
my $date;
my $stage = 'snapshot';
eval {
    $db->begin_work;
    ($date) = $db->selectrow_array("SELECT DATE_FORMAT(`business_date`,'%Y%m%d') FROM `example_dataset` WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `state`='SEALED' FOR UPDATE",undef,$tenant,$dataset);
    die "Dataset unavailable\n" unless defined($date);
    my ($state) = $db->selectrow_array('SELECT `state` FROM `example_export_batch` WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `kind`=? FOR UPDATE',undef,$tenant,$dataset,$kind);
    die "Snapshot not ready\n" unless defined($state) && $state =~ /^(SNAPSHOT_READY|EXPORTING|FILE_READY)$/;
    $db->do("INSERT INTO `$target` (`tenant_id`,`dataset_key`,`batch_key`,`business_id`,`amount_cent`,`text_value`,`operation`,`source_sequence`) SELECT `tenant_id`,`dataset_key`,`batch_key`,`business_id`,`amount_cent`,`text_value`,`operation`,`source_sequence` FROM `$source` WHERE `tenant_id` <=> ? AND `dataset_key`=? ON DUPLICATE KEY UPDATE `id`=`$target`.`id`",undef,$tenant,$dataset);
    $db->do("UPDATE `example_export_batch` SET `state`='EXPORTING' WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `kind`=?",undef,$tenant,$dataset,$kind);
    $db->commit;
    $stage = 'file';
    my $directory = $root;
    for my $part ($scope,$date,$dataset) {
        $directory .= "/$part";
        die "Symlink export directory denied\n" if -l $directory;
        make_path($directory,{mode=>0700}) unless -d $directory;
        die "Directory escaped root\n" unless abs_path($directory) eq $directory;
    }
    my $file = "business_data_$suffix.txt";
    my $path = "$directory/$file";
    my $temp = "$path.$$";
    sysopen(my $fh,$temp,O_WRONLY|O_CREAT|O_EXCL,0600) or die "Cannot create export staging file\n";
    binmode($fh);
    my $sha = Digest::SHA->new(256);
    my $bytes = 0;
    my $rows = 0;
    my $write = sub { my $data=encode('UTF-8',$_[0]); print {$fh} $data or die "Write failed\n"; $sha->add($data); $bytes += length($data); };
    my $query = $db->prepare("SELECT `business_id`,`amount_cent`,`text_value`,`operation` FROM `$target` WHERE `tenant_id` <=> ? AND `dataset_key`=? ORDER BY `business_id`");
    $query->execute($tenant,$dataset);
    while (my $row = $query->fetchrow_arrayref) {
        $write->(encode_row(qw(business_id amount_cent text_value operation))) if $rows == 0;
        $write->(encode_row(@$row));
        $rows++;
    }
    $fh->sync or die "Sync failed\n";
    close($fh) or die "Close failed\n";
    my $digest = $sha->hexdigest;
    publish($temp,$path);
    sync_directory($directory);
    $stage = 'manifest';
    my $manifest = "file=$file\nbatch_id=$dataset\ndata_date=$date\nrows=$rows\nbytes=$bytes\nsha256=$digest\nformat_version=1\n";
    my $ok_temp = "$path.ok.$$";
    sysopen(my $ok,$ok_temp,O_WRONLY|O_CREAT|O_EXCL,0600) or die "Cannot create manifest\n";
    print {$ok} $manifest or die "Manifest write failed\n";
    $ok->sync or die "Manifest sync failed\n";
    close($ok) or die "Manifest close failed\n";
    publish($ok_temp,"$path.ok");
    sync_directory($directory);
    $stage = 'record';
    my $artifact = "$scope/$date/$dataset/$file";
    $db->do("UPDATE `example_export_batch` SET `state`='FILE_READY',`artifact_id`=?,`row_count`=?,`file_size`=?,`sha256`=? WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `kind`=?",undef,$artifact,$rows,$bytes,$digest,$tenant,$dataset,$kind);
    print JSON::PP->new->canonical->encode({artifactId=>$artifact,rows=>$rows,bytes=>$bytes,sha256=>$digest,batchId=>$dataset}),"\n";
    1;
} or do {
    eval { $db->rollback unless $db->{AutoCommit}; };
    # Never leak DSN, SQL or credentials. EXPORTING remains recoverable/unknown, not false SUCCESS.
    die "Export failed at $stage; inspect controlled staging and batch state\n";
};
$db->disconnect;

sub publish {
    my ($temp,$path)=@_;
    if (!link($temp,$path)) {
        die "Unsafe existing artifact\n" unless -f $path && !-l $path;
        open(my $existing,'<:raw',$path) or die "Cannot inspect artifact\n";
        open(my $staged,'<:raw',$temp) or die "Cannot inspect staging\n";
        my $a=Digest::SHA->new(256)->addfile($existing)->hexdigest;
        my $b=Digest::SHA->new(256)->addfile($staged)->hexdigest;
        die "Immutable artifact conflict\n" unless $a eq $b;
        close($existing); close($staged);
    }
    unlink($temp) or die "Cannot remove owned staging file\n";
}
sub sync_directory {
    my ($path)=@_;
    open(my $directory,'<',$path) or die "Cannot open artifact directory\n";
    $directory->sync or die "Directory sync failed\n";
    close($directory) or die "Directory close failed\n";
}
