import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.event.AnalysisEventListener;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

public final class FesodReadWorkload {
    private static final int ROWS = 100_000;

    public static void main(String[] args) throws IOException {
        try (var workbook = new SXSSFWorkbook(64)) {
            workbook.setCompressTempFiles(true);
            var sheet = workbook.createSheet("Data");
            for (int id = 1; id <= ROWS; id++) {
                var row = sheet.createRow(id - 1);
                row.createCell(0).setCellValue(id);
                row.createCell(1).setCellValue("物料-" + id);
                row.createCell(2).setCellValue(id % 31);
                row.createCell(3).setCellValue("组-" + (id % 17));
                row.createCell(4).setCellValue(id / 8.0);
                row.createCell(5).setCellValue("有效");
                row.createCell(6).setCellValue(id * 2);
                row.createCell(7).setCellValue("仓库-" + (id % 12));
            }
            try (var output = Files.newOutputStream(Path.of(args[0]))) {
                workbook.write(output);
            }
        }
    }

    public static void read(String file) {
        class Counts extends AnalysisEventListener<Map<Integer, String>> {
            long rows;
            long cells;
            long idSum;

            @Override
            public void invoke(Map<Integer, String> row, AnalysisContext context) {
                rows++;
                cells += row.size();
                idSum += Long.parseLong(row.get(0));
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {
            }
        }
        var counts = new Counts();
        FesodSheet.read(file, counts).sheet().headRowNumber(0).doRead();
        if (counts.rows != ROWS || counts.cells != 8L * ROWS || counts.idSum != 5_000_050_000L) {
            throw new IllegalStateException("Unexpected XLSX contents: rows=" + counts.rows
                    + ", cells=" + counts.cells + ", idSum=" + counts.idSum);
        }
    }
}
