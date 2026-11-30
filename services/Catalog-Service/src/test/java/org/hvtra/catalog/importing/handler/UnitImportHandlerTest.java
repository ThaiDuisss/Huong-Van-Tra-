package org.hvtra.catalog.importing.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.enums.UnitType;
import org.hvtra.commonservice.common_importing.handler.ParsedImportRow;
import org.hvtra.catalog.repository.UnitRepository;
import org.hvtra.catalog.service.UnitService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UnitImportHandlerTest {

    @Mock
    private UnitRepository unitRepository;
    @Mock
    private UnitService unitService;

    @Test
    void parseExcel_SkipsGuideSheetAndReadsNhapDonViSheet() throws Exception {
        Unit gram = new Unit();
        gram.setId(UUID.randomUUID());
        gram.setName("Gram");
        gram.setSymbol("g");
        gram.setType(UnitType.WEIGHT);
        gram.setStatus(Status.ACTIVE);
        gram.setIsDeleted(false);
        when(unitRepository.findAll()).thenReturn(List.of(gram));

        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        UnitImportHandler handler = new UnitImportHandler(unitRepository, unitService, validator, new ObjectMapper());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet guide = wb.createSheet("Hướng dẫn");
            guide.createRow(0).createCell(0).setCellValue("HƯỚNG DẪN NHẬP ĐƠN VỊ");

            Sheet data = wb.createSheet("Nhập đơn vị");
            Row header = data.createRow(0);
            header.createCell(0).setCellValue("Tên đơn vị (*)");
            header.createCell(1).setCellValue("Ký hiệu (*)");
            header.createCell(2).setCellValue("Phân loại (*)");
            header.createCell(3).setCellValue("Độ chính xác");
            header.createCell(4).setCellValue("Đơn vị gốc");
            header.createCell(5).setCellValue("Tỉ lệ quy đổi");
            header.createCell(6).setCellValue("Trạng thái");

            Row row = data.createRow(1);
            row.createCell(0).setCellValue("Hộp 100g");
            row.createCell(1).setCellValue("hop100g");
            row.createCell(2).setCellValue("Đóng gói");
            row.createCell(3).setCellValue(0);
            row.createCell(4).setCellValue("g");
            row.createCell(5).setCellValue(100);
            row.createCell(6).setCellValue("Đang hoạt động");

            wb.write(out);
        }

        MockMultipartFile file = new MockMultipartFile(
                "file", "units.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                out.toByteArray());

        List<ParsedImportRow> parsed = handler.parseExcel(file);

        assertEquals(1, parsed.size());
        assertEquals("Hộp 100g", parsed.get(0).payload().get("name"));
        assertEquals("hop100g", parsed.get(0).payload().get("symbol"));
        assertEquals(gram.getId().toString(), parsed.get(0).payload().get("baseUnitId"));
        assertEquals(0, new BigDecimal("100").compareTo(new BigDecimal(String.valueOf(parsed.get(0).payload().get("conversionRate")))));
    }
}
