package org.hvtra.catalog.importing.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hvtra.catalog.entity.Category;
import org.hvtra.catalog.entity.Product;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.repository.CategoryRepository;
import org.hvtra.catalog.repository.ProductRepository;
import org.hvtra.commonservice.common_importing.enums.ImportMode;
import org.hvtra.commonservice.common_importing.handler.ParsedImportRow;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductImportLinkTest {
    @Test
    void onlyTheOriginalProductMayKeepAnInactiveCategoryInExcel() throws Exception {
        Category old = new Category();
        old.setId(UUID.randomUUID());
        old.setCategoryCode("TRA");
        old.setStatus(Status.INACTIVE);
        Product first = product("SP01", old);
        Product second = product("SP02", new Category());
        CategoryRepository categories = mock(CategoryRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        when(categories.findAll()).thenReturn(List.of(old));
        when(categories.findAllById(any())).thenReturn(List.of(old));
        when(products.findAllByProductCodeIn(any())).thenReturn(List.of(first, second));

        try (var factory = Validation.buildDefaultValidatorFactory(); var workbook = new XSSFWorkbook()) {
            var handler = new ProductImportHandler(categories, products, null, factory.getValidator(), new ObjectMapper());
            var sheet = workbook.createSheet("Nhập thông tin sản phẩm");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("Mã danh mục");
            header.createCell(1).setCellValue("Tên sản phẩm");
            header.createCell(4).setCellValue("Mã sản phẩm");
            for (int i = 1; i <= 2; i++) {
                var row = sheet.createRow(i);
                row.createCell(0).setCellValue("TRA");
                row.createCell(1).setCellValue("Trà " + i);
                row.createCell(4).setCellValue("SP0" + i);
            }
            var bytes = new ByteArrayOutputStream();
            workbook.write(bytes);
            var file = new MockMultipartFile("file", bytes.toByteArray());
            var rows = handler.parseExcel(file, ImportMode.UPDATE).stream().map(ParsedImportRow::payload).toList();
            var errors = handler.validateAll(rows);
            assertTrue(errors.getFirst().isEmpty());
            assertEquals("categoryId", errors.get(1).getFirst().field());
            assertTrue(handler.validate(rows.getFirst()).isEmpty());
            var create = handler.parseExcel(file, ImportMode.CREATE).getFirst().payload();
            assertTrue(handler.validate(create).stream().anyMatch(e -> "categoryId".equals(e.field())));
        }
    }

    private Product product(String code, Category category) {
        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setProductCode(code);
        product.setCategory(category);
        return product;
    }
}
