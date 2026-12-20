package org.hvtra.catalog.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hvtra.catalog.entity.BomItem;
import org.hvtra.catalog.entity.Category;
import org.hvtra.catalog.entity.Ingredient;
import org.hvtra.catalog.entity.Product;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.entity.PriceConfig;
import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.InventoryPolicy;
import org.hvtra.catalog.event.ImportedPriceConfigEvent;
import org.hvtra.catalog.repository.BomItemRepository;
import org.hvtra.catalog.repository.CategoryRepository;
import org.hvtra.catalog.repository.IngredientRepository;
import org.hvtra.catalog.repository.ProductRepository;
import org.hvtra.catalog.repository.PriceConfigRepository;
import org.hvtra.catalog.repository.ProductVariantRepository;
import org.hvtra.catalog.repository.UnitRepository;
import org.hvtra.catalog.service.PriceConfigService.ItemType;
import org.hvtra.catalog.service.PriceConfigWorkbook;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:priceconfig;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.flyway.enabled=false",
        "security.internal.auth-mode=hmac",
        "security.internal.header-secret=price-config-test-secret"
})
@AutoConfigureMockMvc
@RecordApplicationEvents
class PriceConfigIntegrationTest {

    private static final String PATH = "/api/catalog/price-config";
    private static final String SECRET = "price-config-test-secret";

    @Autowired ApplicationEvents events;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired IngredientRepository ingredients;
    @Autowired UnitRepository units;
    @Autowired CategoryRepository categories;
    @Autowired ProductRepository products;
    @Autowired ProductVariantRepository variants;
    @Autowired PriceConfigRepository configurations;
    @Autowired BomItemRepository bomItems;
    @Autowired PriceConfigWorkbook workbooks;

    @BeforeEach
    void seedDefault() {
        PriceConfig defaults = configurations.findByProductVariantIdIsNull().orElseGet(PriceConfig::new);
        defaults.setProductionCost(BigDecimal.ZERO);
        defaults.setProfitPercent(BigDecimal.ZERO);
        configurations.saveAndFlush(defaults);
    }

    @Test
    void onlyAdminAndManagerCanUsePriceConfigEndpoints() throws Exception {
        mvc.perform(get(PATH).param("type", "INGREDIENT")).andExpect(status().isUnauthorized());
        mvc.perform(as("INVENTORY_STAFF", get(PATH).param("type", "INGREDIENT"))).andExpect(status().isForbidden());
        mvc.perform(as("INVENTORY_STAFF", get(PATH + "/template").param("type", "INGREDIENT"))).andExpect(status().isForbidden());
        mvc.perform(as("INVENTORY_STAFF", multipart(PATH + "/import").param("type", "INGREDIENT"))).andExpect(status().isForbidden());
        mvc.perform(as("INVENTORY_STAFF", multipart(PATH + "/import/preview").param("type", "INGREDIENT")))
                .andExpect(status().isForbidden());
        mvc.perform(as("INVENTORY_STAFF", put(PATH).param("type", "INGREDIENT"))).andExpect(status().isForbidden());
        mvc.perform(as("MANAGER", get(PATH).param("type", "INGREDIENT"))).andExpect(status().isOk());
        mvc.perform(as("SUPER_ADMIN", get(PATH + "/template").param("type", "PRODUCT_VARIANT"))).andExpect(status().isOk());
        mvc.perform(as("INVENTORY_STAFF", post("/api/catalog/product-variants/pricing-quote")
                        .contentType(MediaType.APPLICATION_JSON).content("{}")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void previewsBothIngredientPricesButWritesOnlyEditedCells() throws Exception {
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(workbooks.template(ItemType.INGREDIENT)));
             var output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheetAt(0);
            var original = workbook.getSheetAt(1);
            int start = sheet.getLastRowNum() + 1;
            for (int index = 0; index < 2; index++) {
                String code = index == 0 ? "CDS-G-72" : "DBGK-G-76";
                int sale = index == 0 ? 1000 : 920;
                var row = sheet.createRow(start + index);
                var baseline = original.createRow(start + index);
                row.createCell(0).setCellValue(code);
                baseline.createCell(0).setCellValue(code);
                row.createCell(1).setCellValue(index == 0 ? 680 : 600);
                baseline.createCell(1).setCellValue(0);
                row.createCell(2).setCellValue(sale);
                baseline.createCell(2).setCellValue(sale);
            }
            workbook.write(output);
            var file = new MockMultipartFile("file", output.toByteArray());
            mvc.perform(as("MANAGER", multipart(PATH + "/import/preview").file(file).param("type", "INGREDIENT")))
                    .andExpect(status().isOk()).andExpect(content().json("""
                            [{"code":"CDS-G-72","purchasePrice":"680","sellingPrice":"1000","unchangedSellingPrice":"1000"},
                             {"code":"DBGK-G-76","purchasePrice":"600","sellingPrice":"920","unchangedSellingPrice":"920"}]
                            """));
            var updates = workbooks.read(ItemType.INGREDIENT, file);
            assertEquals(2, updates.size());
            updates.forEach(update -> assertEquals(null, update.sellingPrice()));
        }
    }

    @Test
    void appliesIngredientWorkbookAndRollsBackARejectedBatch() throws Exception {
        String code = "PRICE-CONFIG-QC";
        Unit unit = new Unit();
        unit.setName("Cấu hình giá");
        unit.setSymbol("qc");
        unit.setPrecisionScale(0);
        Ingredient ingredient = new Ingredient();
        ingredient.setIngredientCode(code);
        ingredient.setName("Nguyên liệu kiểm tra");
        ingredient.setUnit(units.saveAndFlush(unit));
        ingredient.setPurchasePricePerUnit(new BigDecimal("10"));
        ingredient.setRetailPricePerUnit(new BigDecimal("20"));
        UUID id = ingredients.saveAndFlush(ingredient).getId();

        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(workbooks.template(ItemType.INGREDIENT)));
             var output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheetAt(0);
            var row = IntStream.rangeClosed(1, sheet.getLastRowNum()).mapToObj(sheet::getRow)
                    .filter(r -> code.equals(r.getCell(0).getStringCellValue())).findFirst().orElseThrow();
            assertEquals(10, row.getCell(1).getNumericCellValue());
            assertEquals(20, row.getCell(2).getNumericCellValue());
            row.getCell(1).setCellValue(15.125678);
            row.getCell(2).setCellValue(25.25);
            workbook.write(output);
            var file = new MockMultipartFile("file", "prices.xlsx", "application/octet-stream", output.toByteArray());
            mvc.perform(as("MANAGER", multipart(PATH + "/import").file(file).param("type", "INGREDIENT")))
                    .andExpect(status().isOk()).andExpect(content().json("{\"updated\":1}"));
        }

        assertEquals(1, events.stream(ImportedPriceConfigEvent.class).count());
        mvc.perform(as("SUPER_ADMIN", put(PATH + "/import").param("type", "INGREDIENT")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"rows":[{"code":"PRICE-CONFIG-QC","purchasePrice":"99"},
                                {"code":"UNKNOWN","purchasePrice":"100"}]}
                                """)))
                .andExpect(status().isBadRequest());
        assertEquals(1, events.stream(ImportedPriceConfigEvent.class).count());
        Ingredient saved = ingredients.findById(id).orElseThrow();
        assertEquals(0, saved.getPurchasePricePerUnit().compareTo(new BigDecimal("15.125678")));
        assertEquals(0, saved.getRetailPricePerUnit().compareTo(new BigDecimal("25.25")));
    }

    @Test
    void updatesOnlyRequestedIngredientPricesAndSkipsIdenticalValues() throws Exception {
        Unit unit = new Unit();
        unit.setName("Đơn vị giá mua");
        unit.setSymbol("batch-unit");
        unit.setPrecisionScale(0);
        Ingredient item = new Ingredient();
        item.setIngredientCode("BATCH-COST");
        item.setName("Giữ nguyên tên");
        item.setUnit(units.saveAndFlush(unit));
        item.setRetailPricePerUnit(BigDecimal.TEN);
        Ingredient before = ingredients.saveAndFlush(item);
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(as("MANAGER", put(attempt == 0 ? PATH + "/import" : PATH).param("type", "INGREDIENT")
                            .contentType(MediaType.APPLICATION_JSON).content("""
                                    {"rows":[{"code":"BATCH-COST","purchasePrice":"5.123456"}]}
                                    """)))
                    .andExpect(status().isOk());
        }
        var imports = events.stream(ImportedPriceConfigEvent.class).toList();
        assertEquals(1, imports.size());
        assertEquals(ItemType.INGREDIENT, imports.get(0).type());
        assertEquals("BATCH-COST", imports.get(0).rows().get(0).code());
        Ingredient after = ingredients.findById(before.getId()).orElseThrow();
        assertEquals(before.getVersion() + 1, after.getVersion());
        assertEquals(before.getName(), after.getName());
        assertEquals(before.getUnit().getId(), after.getUnit().getId());
        assertEquals(0, after.getRetailPricePerUnit().compareTo(BigDecimal.TEN));
        assertEquals(0, after.getPurchasePricePerUnit().compareTo(new BigDecimal("5.123456")));
    }

    @Test
    void calculatesVariantPriceFromBomAndPersistsManualProfit() throws Exception {
        Unit unit = new Unit();
        unit.setName("Đơn vị tính giá");
        unit.setSymbol("cost");
        unit.setPrecisionScale(2);
        unit = units.saveAndFlush(unit);
        Category category = new Category();
        category.setCategoryCode("PRICING-CATEGORY");
        category.setName("Danh mục giá");
        Product product = new Product();
        product.setProductCode("PRICING-PRODUCT");
        product.setName("Sản phẩm tính giá");
        product.setCategory(categories.saveAndFlush(category));
        ProductVariant variant = new ProductVariant();
        variant.setSku("PRICE-VARIANT");
        variant.setVariantName("Mặt hàng tính giá");
        variant.setProduct(products.saveAndFlush(product));
        variant.setQuantity(BigDecimal.ONE);
        variant.setCostPrice(BigDecimal.ZERO);
        variant.setSellingPrice(BigDecimal.ZERO);
        variant.setInventoryPolicy(InventoryPolicy.TRACK_STOCK);
        variant.setUnit(unit);
        UUID variantId = variants.saveAndFlush(variant).getId();

        Ingredient ingredient = new Ingredient();
        ingredient.setIngredientCode("PRICING-BOM");
        ingredient.setName("Nguyên liệu tính giá");
        ingredient.setUnit(unit);
        ingredient.setPurchasePricePerUnit(new BigDecimal("20"));
        BomItem component = new BomItem();
        component.setProductVariantId(variantId);
        component.setIngredient(ingredients.saveAndFlush(ingredient));
        component.setQuantity(new BigDecimal("100"));
        component.setUnit(unit);
        component.setWasteRate(new BigDecimal("10"));
        bomItems.saveAndFlush(component);
        UUID defaultId = configurations.findByProductVariantIdIsNull().orElseThrow().getId();
        mvc.perform(as("MANAGER", get(PATH).param("type", "PRODUCT_VARIANT").param("search", "khong-ton-tai")))
                .andExpect(status().isOk()).andExpect(content().json("""
                        {"totalElements":0,"content":[{"id":"%s","code":null,"productionCost":0,"profitPercent":0}]}
                        """.formatted(defaultId)));

        mvc.perform(as("MANAGER", put(PATH).param("type", "PRODUCT_VARIANT")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"rows":[{"id":"%s","productionCost":"125","profitPercent":"7.5"}]}
                                """.formatted(defaultId))))
                .andExpect(status().isOk());
        mvc.perform(as("MANAGER", get(PATH).param("type", "PRODUCT_VARIANT").param("page", "1")))
                .andExpect(status().isOk()).andExpect(content().json("""
                        {"totalElements":1,"content":[{"id":"%s","code":null,"productionCost":125,"profitPercent":7.5}]}
                        """.formatted(defaultId)));
        assertEquals(0, variants.findById(variantId).orElseThrow().getSellingPrice().compareTo(BigDecimal.ZERO));

        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(workbooks.template(ItemType.PRODUCT_VARIANT)));
             var output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheetAt(0);
            assertEquals("Mặc định", sheet.getRow(1).getCell(0).getStringCellValue());
            assertEquals(125, sheet.getRow(1).getCell(1).getNumericCellValue());
            assertEquals(7.5, sheet.getRow(1).getCell(2).getNumericCellValue());
            var row = sheet.getRow(2);
            assertEquals("PRICE-VARIANT", row.getCell(0).getStringCellValue());
            assertEquals(0, row.getCell(1).getNumericCellValue());
            assertEquals(0, row.getCell(2).getNumericCellValue());
            row.getCell(1).setCellValue(500);
            var percent = row.getCell(2);
            var style = workbook.createCellStyle();
            style.setDataFormat(workbook.createDataFormat().getFormat("0%"));
            percent.setCellStyle(style);
            percent.setCellValue(0.20);
            workbook.write(output);
            var file = new MockMultipartFile("file", "variants.xlsx", "application/octet-stream", output.toByteArray());
            mvc.perform(as("MANAGER", multipart(PATH + "/import/preview").file(file).param("type", "PRODUCT_VARIANT")))
                    .andExpect(status().isOk()).andExpect(content().json("""
                            [{"rowNumber":2,"code":"Mặc định","productionCost":"125","profitPercent":"7.5"},
                             {"rowNumber":3,"code":"PRICE-VARIANT","productionCost":"500","profitPercent":"20","sellingPrice":"0","unchangedSellingPrice":"0"}]
                            """));
            assertEquals(0, variants.findById(variantId).orElseThrow().getSellingPrice().signum());
            mvc.perform(as("MANAGER", multipart(PATH + "/import").file(file).param("type", "PRODUCT_VARIANT")))
                    .andExpect(status().isOk()).andExpect(content().json("""
                    {"updated":1}
                    """));
        }
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(workbooks.template(ItemType.PRODUCT_VARIANT)));
             var output = new ByteArrayOutputStream()) {
            var row = workbook.getSheetAt(0).getRow(2);
            assertEquals(500, row.getCell(1).getNumericCellValue());
            assertEquals(20, row.getCell(2).getNumericCellValue());
            assertEquals(3240, row.getCell(3).getNumericCellValue());
            workbook.write(output);
            var original = new MockMultipartFile("file", output.toByteArray());
            mvc.perform(as("MANAGER", multipart(PATH + "/import/preview").file(original).param("type", "PRODUCT_VARIANT")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].code").value("Mặc định"))
                    .andExpect(jsonPath("$[1].code").value("PRICE-VARIANT"))
                    .andExpect(jsonPath("$[1].productionCost").value("500"))
                    .andExpect(jsonPath("$[1].profitPercent").value("20"))
                    .andExpect(jsonPath("$[1].sellingPrice").value("3240"))
                    .andExpect(jsonPath("$[1].unchangedProductionCost").value("500"))
                    .andExpect(jsonPath("$[1].unchangedProfitPercent").value("20"))
                    .andExpect(jsonPath("$[1].unchangedSellingPrice").value("3240"));
            assertEquals(0, workbooks.read(ItemType.PRODUCT_VARIANT, original).size());
            output.reset();
            row.getCell(2).setCellValue(25);
            workbook.write(output);
            var changes = workbooks.read(ItemType.PRODUCT_VARIANT, new MockMultipartFile("file", output.toByteArray()));
            assertEquals(1, changes.size());
            assertEquals(null, changes.getFirst().sellingPrice());
            assertEquals(BigDecimal.valueOf(25), changes.getFirst().profitPercent());
        }
        ProductVariant suggested = variants.findById(variantId).orElseThrow();
        assertEquals(0, suggested.getCostPrice().compareTo(new BigDecimal("2200")));
        assertEquals(0, suggested.getSellingPrice().compareTo(new BigDecimal("3240")));

        mvc.perform(as("SUPER_ADMIN", put(PATH).param("type", "PRODUCT_VARIANT")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"rows":[{"code":"PRICE-VARIANT","sellingPrice":"3500"}]}
                                """)))
                .andExpect(status().isOk());
        assertEquals(0, configurations.findByProductVariantId(variantId).orElseThrow()
                .getProfitPercent().compareTo(new BigDecimal("29.629630")));
        mvc.perform(as("MANAGER", get(PATH).param("type", "PRODUCT_VARIANT").param("search", "PRICE-VARIANT")))
                .andExpect(status().isOk()).andExpect(content().json("""
                        {"totalElements":1,"content":[{"code":null,"productionCost":125,"profitPercent":7.5},
                        {"code":"PRICE-VARIANT","costPrice":2200,
                        "productionCost":500,"profitPercent":29.629630,"sellingPrice":3500}]}
                        """));
        mvc.perform(as("MANAGER", put(PATH).param("type", "PRODUCT_VARIANT")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"rows":[{"id":"%s","productionCost":"500","profitPercent":"20"},
                                         {"code":"PRICE-VARIANT","profitPercent":"20"}]}
                                """.formatted(defaultId))))
                .andExpect(status().isOk());
        assertEquals(true, configurations.findByProductVariantId(variantId).isEmpty());
        assertEquals(0, variants.findById(variantId).orElseThrow().getSellingPrice().compareTo(new BigDecimal("3240")));
    }

    @Test
    void updatesOnlyChangedDefaultAndRejectsDuplicateEvenWhenOriginalIsUnchanged() throws Exception {
        var bytes = workbooks.template(ItemType.PRODUCT_VARIANT);
        var unchanged = new MockMultipartFile("file", bytes);
        assertEquals(0, workbooks.read(ItemType.PRODUCT_VARIANT, unchanged).size());
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes));
             var output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheetAt(0);
            var duplicate = sheet.createRow(sheet.getLastRowNum() + 1);
            duplicate.createCell(0).setCellValue("  MẶC ĐỊNH ");
            duplicate.createCell(1).setCellValue(45);
            workbook.write(output);
            var file = new MockMultipartFile("file", output.toByteArray());
            mvc.perform(as("MANAGER", multipart(PATH + "/import/preview").file(file).param("type", "PRODUCT_VARIANT")))
                    .andExpect(status().isBadRequest());
            sheet.removeRow(duplicate);
            sheet.getRow(1).getCell(1).setCellValue(45);
            output.reset();
            workbook.write(output);
            file = new MockMultipartFile("file", output.toByteArray());
            UUID id = configurations.findByProductVariantIdIsNull().orElseThrow().getId();
            mvc.perform(as("MANAGER", multipart(PATH + "/import/preview").file(file).param("type", "PRODUCT_VARIANT")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].code").value("Mặc định"))
                    .andExpect(jsonPath("$[0].id").value(id.toString()))
                    .andExpect(jsonPath("$[0].productionCost").value("45"))
                    .andExpect(jsonPath("$[0].sellingPrice").value(""));
            mvc.perform(as("MANAGER", multipart(PATH + "/import").file(file).param("type", "PRODUCT_VARIANT")))
                    .andExpect(status().isOk()).andExpect(content().json("{\"updated\":1}"));
            assertEquals(0, configurations.findById(id).orElseThrow().getProductionCost().compareTo(BigDecimal.valueOf(45)));
        }
    }

    @Test
    void templateIncludesEveryBatchAndOnlyImportsChangedPrices() throws Exception {
        ingredients.saveAllAndFlush(IntStream.range(0, 501).mapToObj(index -> {
            var item = new Ingredient();
            item.setIngredientCode("TEMPLATE-" + (1000 + index));
            item.setName("Nguyên liệu mẫu " + index);
            return item;
        }).toList());
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(workbooks.template(ItemType.INGREDIENT)));
             var output = new ByteArrayOutputStream()) {
            var sheet = workbook.getSheetAt(0);
            var rows = IntStream.rangeClosed(1, sheet.getLastRowNum()).mapToObj(sheet::getRow)
                    .filter(row -> row.getCell(0).getStringCellValue().startsWith("TEMPLATE-")).toList();
            assertEquals(501, rows.size());
            var last = rows.getLast();
            assertEquals("TEMPLATE-1500", last.getCell(0).getStringCellValue());
            assertEquals(0, last.getCell(1).getNumericCellValue());
            assertEquals(0, last.getCell(2).getNumericCellValue());
            last.getCell(2).setCellValue(1200);
            workbook.write(output);
            var changes = workbooks.read(ItemType.INGREDIENT, new MockMultipartFile("file", output.toByteArray()));
            assertEquals(1, changes.size());
            assertEquals("TEMPLATE-1500", changes.getFirst().code());
        }
    }

    @Test
    void bulkUpdateRollsBackEarlierChunksWhenLaterChunkFails() throws Exception {
        var rows = IntStream.range(0, 51).mapToObj(index -> {
            var ingredient = new Ingredient();
            ingredient.setIngredientCode("PRICE-BULK-" + index);
            ingredient.setName("Nguyên liệu cập nhật theo lô " + index);
            ingredient.setRetailPricePerUnit(BigDecimal.TEN);
            return ingredient;
        }).toList();
        var saved = ingredients.saveAllAndFlush(rows);
        var codes = saved.stream().map(Ingredient::getIngredientCode).toList();
        var ids = saved.stream().map(Ingredient::getId).toList();
        var invalidCodes = new ArrayList<>(codes.subList(0, 50));
        invalidCodes.add("UNKNOWN-PRICE-BULK");

        mvc.perform(as("MANAGER", put(PATH).param("type", "INGREDIENT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("rows", invalidCodes.stream().map(code -> Map.of("code", code, "sellingPrice", "25")).toList())))))
                .andExpect(status().isBadRequest());
        for (Ingredient ingredient : ingredients.findAllById(ids)) {
            assertEquals(0, ingredient.getRetailPricePerUnit().compareTo(BigDecimal.TEN));
        }

        mvc.perform(as("MANAGER", put(PATH).param("type", "INGREDIENT")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("rows", codes.stream().map(code -> Map.of("code", code, "sellingPrice", "25")).toList())))))
                .andExpect(status().isOk()).andExpect(content().json("""
                        {"updated":51}
                        """));
        for (Ingredient ingredient : ingredients.findAllById(ids)) {
            assertEquals(0, ingredient.getRetailPricePerUnit().compareTo(new BigDecimal("25")));
        }
    }

    private MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) throws Exception {
        String user = "00000000-0000-0000-0000-000000000021";
        String requestId = UUID.randomUUID().toString();
        String authorization = "Bearer price-config-test";
        String message = String.join("\n", user, role, requestId, authorization);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        return request.header(HeaderConstants.HEADER_USER_ID, user)
                .header(HeaderConstants.HEADER_USER_ROLES, role)
                .header(HeaderConstants.HEADER_CORRELATION_ID, requestId)
                .header(HeaderConstants.HEADER_AUTHOR, authorization)
                .header(HeaderConstants.HEADER_SIGNATURE, signature);
    }
}
