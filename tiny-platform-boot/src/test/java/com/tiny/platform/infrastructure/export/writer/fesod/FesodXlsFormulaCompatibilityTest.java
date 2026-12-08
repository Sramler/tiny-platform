package com.tiny.platform.infrastructure.export.writer.fesod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.analysis.v03.handlers.FormulaRecordHandler;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.event.AnalysisEventListener;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FesodXlsFormulaCompatibilityTest {

    @Test
    void readsCachedNumericTextAndBooleanResultsFromLegacyWorkbook(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("cached-formulas.xls");
        try (var workbook = new HSSFWorkbook()) {
            var row = workbook.createSheet("Formulas").createRow(0);
            row.createCell(0).setCellValue(21);
            row.createCell(1).setCellFormula("A1*2");
            row.createCell(2).setCellFormula("IF(A1=21,\"yes\",\"no\")");
            row.createCell(3).setCellFormula("A1=21");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
            try (var output = Files.newOutputStream(file)) {
                workbook.write(output);
            }
        }

        List<Map<Integer, String>> rows = new ArrayList<>();
        FesodSheet.read(file.toFile(), new AnalysisEventListener<Map<Integer, String>>() {
            @Override
            public void invoke(Map<Integer, String> row, AnalysisContext context) {
                rows.add(row);
            }

            @Override
            public void doAfterAllAnalysed(AnalysisContext context) {
            }
        }).sheet().headRowNumber(0).doRead();

        assertEquals(List.of(Map.of(0, "21", 1, "42", 2, "yes", 3, "true")), rows);
    }

    @Test
    void formulaHandlerHasOneRuntimeDefinition() throws IOException {
        String resource = FormulaRecordHandler.class.getName().replace('.', '/') + ".class";
        assertEquals(1, Collections.list(FormulaRecordHandler.class.getClassLoader().getResources(resource)).size());
        assertEquals(FesodSheet.class.getProtectionDomain().getCodeSource().getLocation(),
                FormulaRecordHandler.class.getProtectionDomain().getCodeSource().getLocation());
    }
}
