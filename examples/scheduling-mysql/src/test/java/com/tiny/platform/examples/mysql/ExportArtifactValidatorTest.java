package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.ExportArtifactValidator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExportArtifactValidatorTest {
    private final DatasetIdentity identity = new DatasetIdentity(null, "e2e_unload_11223344");
    private final ExportArtifactValidator validator = new ExportArtifactValidator();
    private static final String HEADER = "business_id\1amount_cent\1text_value\1operation\n";
    private byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private byte[] manifest(byte[] content, int rows) throws Exception {
        return bytes("file=business_data_full.txt\nbatch_id=" + identity.key()
                + "\ndata_date=20260921\nrows=" + rows + "\nbytes=" + content.length + "\nsha256="
                + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)) + "\nformat_version=1\n");
    }
    @Test void decodesPerlEscapesAndNullWithoutLosingText() throws Exception {
        byte[] input = bytes(HEADER + "1\1-12\1中文\\1\\n\\r\\\\N\1FULL\n2\1" + "0\1\\N\1FULL\n");
        var result = validator.validate(identity, "FULL", input, manifest(input, 2));
        assertEquals("中文\1\n\r\\N", result.rows().get(0).text());
        assertNull(result.rows().get(1).text());
        assertEquals(-12, result.rows().get(0).amountCent());
    }
    @Test void emptyMustBeZeroBytes() throws Exception {
        assertTrue(validator.validate(identity, "FULL", new byte[0], manifest(new byte[0], 0)).rows().isEmpty());
        byte[] input = bytes(HEADER);
        assertThrows(IllegalArgumentException.class, () -> validator.validate(identity, "FULL", input, manifest(input, 0)));
    }
    @Test void acceptsActualPerlEncoderOutput() throws Exception {
        var process = new ProcessBuilder("perl", "-I", "scripts", "-MTinyExportFormat=encode_row", "-e",
                "print encode_row(qw(business_id amount_cent text_value operation)); "
                + "print encode_row(1,12,qq(line\\nctrl\\x01return\\r), 'FULL'); "
                + "print encode_row(2,0,undef,'FULL');").start();
        assertTrue(process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS), "Perl encoder timeout");
        assertEquals(0, process.exitValue(), new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
        byte[] content = process.getInputStream().readAllBytes();
        var result = validator.validate(identity, "FULL", content, manifest(content, 2));
        assertEquals("line\nctrl\1return\r", result.rows().get(0).text());
        assertNull(result.rows().get(1).text());
    }
    @Test void rejectsMalformedRowsEvenWithMatchingHash() {
        for (String row : new String[]{"1\1x\1a\1FULL\n", "1\1" + "0\1\\x\1FULL\n", "1\1" + "0\1raw\r\1FULL\n",
                "1\1" + "0\1a\1FULL", "1\1" + "0\1a\1FULL\n1\1" + "0\1b\1FULL\n"}) {
            byte[] input = bytes(HEADER + row);
            assertThrows(IllegalArgumentException.class, () -> validator.validate(identity, "FULL", input, manifest(input, 1)));
        }
    }
    @Test void rejectsTamperingWrongBatchAndInvalidUtf8() throws Exception {
        byte[] input = bytes(HEADER + "1\1" + "0\1a\1FULL\n");
        byte[] ok = manifest(input, 1);
        byte[] corrupted = input.clone(); corrupted[corrupted.length - 3] = 'D';
        assertThrows(IllegalArgumentException.class, () -> validator.validate(identity, "FULL", corrupted, ok));
        assertThrows(IllegalArgumentException.class, () -> validator.validate(new DatasetIdentity(null,"e2e_unload_55667788"), "FULL", input, ok));
        byte[] malformed = {(byte)0xc3, (byte)0x28};
        assertThrows(IllegalArgumentException.class, () -> validator.validate(identity, "FULL", malformed, manifest(malformed, 1)));
    }
}
