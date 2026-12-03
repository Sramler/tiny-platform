use strict;
use warnings;
use utf8;
use FindBin;
use lib $FindBin::Bin;
use TinyExportFormat qw(encode_field decode_field encode_row decode_row);
use Test::More;
my @values=(undef,'',"中文\x01换行\n回车\r",'\\N','\\','literal n');
for my $value (@values) { is(decode_field(encode_field($value)),$value,'field round trip'); }
is_deeply([decode_row(encode_row(@values))],\@values,'row round trip');
is(encode_field(undef),'\\N','NULL marker');
isnt(encode_field('\\N'),'\\N','literal is not NULL');
eval { decode_field('\\x'); }; like($@,qr/Invalid field escape/,'unknown escape rejected');
eval { decode_row('missing newline'); }; like($@,qr/Missing LF/,'truncated row rejected');
eval { decode_field("raw\rreturn"); }; like($@,qr/Unescaped control/,'raw control rejected');
done_testing();
