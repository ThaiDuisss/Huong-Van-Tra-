package org.hvtra.iventoryservice.importing.handler;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class GoodsReceiptImportHandlerTest {
    private final GoodsReceiptImportHandler handler = new GoodsReceiptImportHandler(
            mock(CatalogClient.class), null, null, null, null, null);

    @Test
    void rejectsOrphanIngredientWithSheetAndRow() throws Exception {
        var file = workbook(false);
        assertThatThrownBy(() -> handler.parseExcel(file)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Nguyên liệu dòng 3").hasMessageContaining("ORPHAN11");
    }

    @Test
    void rejectsDuplicateReceiptEvenWhenLocationsDiffer() throws Exception {
        var file = workbook(true);
        assertThatThrownBy(() -> handler.parseExcel(file)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("trùng Ref QAV11").hasMessageContaining("dòng 2 và dòng 3");
    }

    private MockMultipartFile workbook(boolean duplicate) throws Exception {
        try (var workbook = new XSSFWorkbook(); var out = new ByteArrayOutputStream()) {
            var receipts = workbook.createSheet("Phiếu nhập");
            row(receipts, 0, "Ref *", "Mã nhà cung cấp *", "Mã kho nhận hàng *");
            row(receipts, 1, "QAV11", "NCC01", "LOC-KHO-TONG");
            if (duplicate) row(receipts, 2, "QAV11", "NCC01", "LOC-KE-A1");
            var lines = workbook.createSheet("Nguyên liệu");
            row(lines, 0, "Ref Phiếu nhập *", "Mã nguyên liệu *", "Nguyên liệu mới", "Đơn vị", "Số lượng *", "Ghi chú");
            row(lines, 1, "QAV11", "NL01", "", "Gram", "10");
            row(lines, 2, duplicate ? "QAV11" : "ORPHAN11", "NL02", "", "Gram", "5");
            workbook.write(out);
            return new MockMultipartFile("file", "receipt.xlsx", null, out.toByteArray());
        }
    }

    private void row(Sheet sheet, int index, String... values) {
        var row = sheet.createRow(index);
        for (int i = 0; i < values.length; i++) row.createCell(i).setCellValue(values[i]);
    }
}
