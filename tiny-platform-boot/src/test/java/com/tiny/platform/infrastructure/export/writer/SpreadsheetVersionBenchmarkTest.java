package com.tiny.platform.infrastructure.export.writer;

import com.sun.management.ThreadMXBean;
import com.tiny.platform.infrastructure.export.core.PrivateTemporaryFiles;
import com.tiny.platform.infrastructure.export.service.SheetWriteModel;
import com.tiny.platform.infrastructure.export.writer.fesod.FesodWriterAdapter;
import com.tiny.platform.infrastructure.export.writer.poi.POIWriterAdapter;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.event.AnalysisEventListener;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.Comment;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Run in its own JVM because the platform writers install a global POI temporary-file strategy.
@EnabledIfEnvironmentVariable(named = "TINY_XLSX_BENCH_FIXTURES", matches = ".+")
class SpreadsheetVersionBenchmarkTest {
    private static final int WARMUP = 4;
    private static final int SAMPLES = 9;
    private static final ThreadMXBean ALLOCATION = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    @Test
    void compareSpreadsheetVersions(@TempDir Path temp) throws Exception {
        Path fixtures = Path.of(System.getenv("TINY_XLSX_BENCH_FIXTURES"));
        Path scratch = Files.createDirectory(temp.resolve("scratch"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var privateFiles = new PrivateTemporaryFiles(scratch.toRealPath(), 100L * 1024 * 1024);
        var poi = new POIWriterAdapter(64, 1_048_576, true, privateFiles);
        var fesod = new FesodWriterAdapter(64, 1_048_576, privateFiles);
        Path output = temp.resolve("sample.xlsx");
        System.out.println("XLSX Runtime POI: " + OPCPackage.class.getProtectionDomain().getCodeSource().getLocation());
        System.out.println("XLSX Runtime Fesod: " + FesodSheet.class.getProtectionDomain().getCodeSource().getLocation());
        int[] sizes = Boolean.getBoolean("tiny.xlsx.bench.quick")
                ? new int[]{10_000} : new int[]{10_000, 50_000};
        for (int rows : sizes) {
            Path input = fixtures.resolve(rows + ".xlsx");
            if (Files.notExists(input)) {
                Path generated = Files.createTempFile(fixtures, "fixture-", ".xlsx");
                try {
                    write(poi, rows, generated);
                    Files.move(generated, input);
                } finally {
                    Files.deleteIfExists(generated);
                }
            }
            for (int i = -WARMUP; i < SAMPLES; i++) {
                if (i % 2 == 0) {
                    measureRead("poi-read", rows, i, input, () -> readPoi(input));
                    measureRead("fesod-read", rows, i, input, () -> readFesod(input));
                    measureWrite("poi-write", poi, rows, i, output);
                    measureWrite("fesod-write", fesod, rows, i, output);
                } else {
                    measureWrite("fesod-write", fesod, rows, i, output);
                    measureWrite("poi-write", poi, rows, i, output);
                    measureRead("fesod-read", rows, i, input, () -> readFesod(input));
                    measureRead("poi-read", rows, i, input, () -> readPoi(input));
                }
                try (var entries = Files.list(scratch)) {
                    assertEquals(0, entries.count(), "private scratch must be empty after writing");
                }
            }
        }
    }

    private static void measureRead(String name, int rows, int sample, Path file,
                                    CheckedRead reader) throws Exception {
        long allocated = ALLOCATION.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        Facts result = reader.read();
        long elapsed = System.nanoTime() - start;
        long bytes = ALLOCATION.getCurrentThreadAllocatedBytes() - allocated;
        validate(rows, result);
        report(name, rows, sample, elapsed, bytes, Files.size(file));
    }

    private static void measureWrite(String name, WriterAdapter writer, int rows, int sample,
                                     Path file) throws Exception {
        long allocated = ALLOCATION.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        write(writer, rows, file);
        long elapsed = System.nanoTime() - start;
        long bytes = ALLOCATION.getCurrentThreadAllocatedBytes() - allocated;
        validate(rows, readPoi(file));
        report(name, rows, sample, elapsed, bytes, Files.size(file));
        Files.delete(file);
    }

    private static void report(String name, int rows, int sample, long ns, long bytes, long size) {
        if (sample >= 0) {
            System.out.printf("XLSX_SAMPLE,%s,%d,%d,%d,%d,%d%n", name, rows, sample, ns, bytes, size);
        }
    }

    private static void validate(int rows, Facts result) {
        assertEquals(rows, result.rows);
        assertEquals((long) rows * (rows + 1) / 2, result.idSum);
        assertEquals(8L * rows, result.cells);
    }

    private static void write(WriterAdapter writer, int rows, Path path) throws Exception {
        var sheet = new SheetWriteModel();
        sheet.setSheetName("Data");
        sheet.setRows(IntStream.rangeClosed(1, rows).<List<Object>>mapToObj(i ->
                List.of(i, "物料-" + i, i % 31, "组-" + (i % 17), i / 8.0, "有效", i * 2, "仓库-" + (i % 12)))
                .iterator());
        try (var out = Files.newOutputStream(path)) {
            writer.writeMultiSheet(out, List.of(sheet));
        }
    }

    private static Facts readPoi(Path file) throws Exception {
        var facts = new Facts();
        try (var pkg = OPCPackage.open(file.toFile(), PackageAccess.READ)) {
            var reader = new XSSFReader(pkg, true);
            reader.setUseReadOnlySharedStringsTable(true);
            var sheets = reader.getSheetsData();
            try (var stream = sheets.next()) {
                var parser = XMLHelper.newXMLReader();
                parser.setContentHandler(new XSSFSheetXMLHandler(reader.getStylesTable(),
                        reader.getSharedStringsTable(), new XSSFSheetXMLHandler.SheetContentsHandler() {
                    public void startRow(int rowNum) {}
                    public void endRow(int rowNum) { facts.rows++; }

                    // POI 5.5.1 calls the XSSF overload. POI 6 uses the common interface.
                    public void cell(String ref, String value, XSSFComment comment) {
                        cell(ref, value, (Comment) comment);
                    }

                    public void cell(String ref, String value, Comment comment) {
                        facts.cells++;
                        if (ref.charAt(0) == 'A' && Character.isDigit(ref.charAt(1))) {
                            facts.idSum += Long.parseLong(value);
                        }
                    }
                }, new DataFormatter(java.util.Locale.ROOT), false));
                parser.parse(new InputSource(stream));
            }
        }
        return facts;
    }

    private static Facts readFesod(Path file) {
        var facts = new Facts();
        FesodSheet.read(file.toFile(), new AnalysisEventListener<Map<Integer, String>>() {
            public void invoke(Map<Integer, String> row, AnalysisContext context) {
                facts.rows++;
                facts.cells += row.size();
                facts.idSum += Long.parseLong(row.get(0));
            }
            public void doAfterAllAnalysed(AnalysisContext context) {}
        }).sheet().headRowNumber(0).doRead();
        return facts;
    }

    private static final class Facts {
        private int rows;
        private long cells;
        private long idSum;
    }

    @FunctionalInterface
    private interface CheckedRead {
        Facts read() throws Exception;
    }
}
