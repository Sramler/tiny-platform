package TinyExportFormat;
use strict;
use warnings;
use Exporter 'import';
our @EXPORT_OK = qw(encode_field decode_field encode_row decode_row);

sub encode_field {
    my ($value) = @_;
    return '\\N' unless defined $value;
    $value =~ s/\\/\\\\/g;
    $value =~ s/\x01/\\1/g;
    $value =~ s/\n/\\n/g;
    $value =~ s/\r/\\r/g;
    return $value;
}
sub decode_field {
    my ($value) = @_;
    return undef if $value eq '\\N';
    die "Unescaped control character\n" if $value =~ /[\x01\n\r]/;
    my $result = '';
    while (length $value) {
        if ($value =~ s/^([^\\]+)//) { $result .= $1; next; }
        die "Invalid field escape\n" unless $value =~ s/^\\([\\1nr])//;
        my %escape = ('\\' => '\\', '1' => "\x01", 'n' => "\n", 'r' => "\r");
        $result .= $escape{$1};
    }
    return $result;
}
sub encode_row { return join("\x01", map { encode_field($_) } @_)."\n"; }
sub decode_row {
    my ($line) = @_;
    die "Missing LF terminator\n" unless $line =~ s/\n$//;
    return map { decode_field($_) } split(/\x01/, $line, -1);
}
1;
