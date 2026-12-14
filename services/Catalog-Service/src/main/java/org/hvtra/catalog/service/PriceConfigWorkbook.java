package org.hvtra.catalog.service;

import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.NumberToTextConverter;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hvtra.catalog.dto.request.PriceConfigUpdate;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.catalog.service.PriceConfigService.ItemType;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class PriceConfigWorkbook {

    public static final String DEFAULT_SKU = "Mặc định";
    private static final String ORIGINAL = "Giá ban đầu";
    private final PriceConfigService service;

    private static final List<String> VARIANT_HEADERS = List.of(
            "SKU", "Chi phí sản xuất", "Lợi nhuận (%)", "Giá bán");
    private static final List<String> INGREDIENT_HEADERS = List.of(
            "Mã nguyên liệu", "Giá nhập / đơn vị", "Giá bán / đơn vị");

    public byte[] template(ItemType type) throws IOException {
        try (var workbook = new SXSSFWorkbook(100); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet(sheetName(type));
            var header = sheet.createRow(0);
            var style = workbook.createCellStyle();
            var font = workbook.createFont();
            font.setBold(true);
            style.setFont(font);
            List<String> headers = headers(type);
            for (int column = 0; column < headers.size(); column++) {
                var cell = header.createCell(column);
                cell.setCellValue(headers.get(column));
                cell.setCellStyle(style);
                sheet.setColumnWidth(column, 24 * 256);
            }
            var textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            sheet.setDefaultColumnStyle(0, textStyle);
            sheet.createFreezePane(1, 1);
            var original = workbook.createSheet(ORIGINAL);
            workbook.setSheetHidden(1, true);
            service.exportPrices(type, item -> {
                int index = sheet.getLastRowNum() + 1;
                writeRow(sheet.createRow(index), type, item);
                writeRow(original.createRow(index), type, item);
            });
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static void writeRow(Row row, ItemType type, PriceConfigService.TemplateRow item) {
        row.createCell(0).setCellValue(item.code());
        writePrice(row, 1, item.firstPrice());
        writePrice(row, 2, item.secondPrice());
        if (type == ItemType.PRODUCT_VARIANT) writePrice(row, 3, item.sellingPrice());
    }

    private static void writePrice(Row row, int column, BigDecimal amount) {
        BigDecimal value = amount == null ? BigDecimal.ZERO : amount;
        var cell = row.createCell(column);
        if (value.stripTrailingZeros().precision() > 15) cell.setCellValue(value.toPlainString());
        else cell.setCellValue(value.doubleValue());
    }

    private static BigDecimal changed(Row original, int column, BigDecimal value) {
        if (original == null || value == null) return value;
        BigDecimal previous = number(text(original.getCell(column)));
        return previous != null && previous.compareTo(value) == 0 ? null : value;
    }

    public List<PriceConfigUpdate> read(ItemType type, MultipartFile file) {
        return parse(type, file, false).stream().map(ParsedRow::update).toList();
    }

    public List<ParsedRow> readRows(ItemType type, MultipartFile file) {
        return parse(type, file, type == ItemType.PRODUCT_VARIANT);
    }

    private List<ParsedRow> parse(ItemType type, MultipartFile file, boolean includeUnchanged) {
        if (file.isEmpty() || file.getSize() > 2L * 1024 * 1024) {
            throw new BadRequestException("Vui lòng tải tệp Excel có dung lượng tối đa 2 MB.");
        }
        try (var workbook = new XSSFWorkbook(file.getInputStream())) {
            var sheet = workbook.getSheet(sheetName(type));
            if (sheet == null) throw new BadRequestException("Vui lòng dùng đúng mẫu Excel của tab đang chọn.");
            List<String> headers = headers(type);
            Row header = sheet.getRow(0);
            for (int column = 0; column < headers.size(); column++) {
                if (header == null || !headers.get(column).equals(text(header.getCell(column)))) {
                    throw new BadRequestException("Tiêu đề cột không khớp với mẫu Excel.");
                }
            }

            Sheet baseline = workbook.getSheet(ORIGINAL);
            var originals = new HashMap<String, Row>();
            if (baseline != null) {
                for (Row row : baseline) originals.put(text(row.getCell(0)).toUpperCase(Locale.ROOT), row);
            }
            var seen = new HashSet<String>();
            List<ParsedRow> updates = new ArrayList<>();
            for (Row row : sheet) {
                if (row.getRowNum() == 0) continue;
                var values = new ArrayList<String>(headers.size());
                for (int column = 0; column < headers.size(); column++) values.add(text(row.getCell(column)));
                if (values.stream().allMatch(String::isEmpty)) continue;
                if (values.getFirst().isBlank()) {
                    throw new BadRequestException("Dòng " + (row.getRowNum() + 1) + ": Vui lòng nhập mã.");
                }
                String code = values.getFirst();
                String key = code.toUpperCase(Locale.ROOT);
                boolean defaults = type == ItemType.PRODUCT_VARIANT && DEFAULT_SKU.equalsIgnoreCase(code);
                if (!seen.add(key)) {
                    throw new BadRequestException("Dòng " + (row.getRowNum() + 1) + ": "
                            + (defaults ? "Chỉ được có một dòng Mặc định." : "Mã xuất hiện nhiều lần."));
                }
                try {
                    Row original = originals.get(key);
                    boolean ingredient = type == ItemType.INGREDIENT;
                    BigDecimal firstValue = number(values.get(1));
                    BigDecimal secondValue = ingredient ? number(values.get(2)) : percentage(row.getCell(2), values.get(2));
                    BigDecimal first = changed(original, 1, firstValue);
                    BigDecimal second = changed(original, 2, secondValue);
                    BigDecimal sellingValue = ingredient ? secondValue : number(values.get(3));
                    BigDecimal sale = ingredient ? null : changed(original, 3, sellingValue);
                    if (defaults && sale != null) {
                        if (sale.signum() != 0) throw new BadRequestException("Dòng Mặc định không có giá bán.");
                        sale = null;
                    }
                    if (!includeUnchanged && original != null && first == null && second == null && sale == null) continue;
                    if (!includeUnchanged && updates.size() == PriceConfigService.MAX_ROWS) {
                        throw new BadRequestException("Mỗi lần chỉ được cập nhật tối đa 500 dòng giá.");
                    }
                    PriceConfigUpdate update = ingredient
                            ? new PriceConfigUpdate(code, null, null, second, first)
                            : new PriceConfigUpdate(defaults ? null : code, defaults ? service.defaultId() : null,
                                    first, second, sale, null);
                    updates.add(new ParsedRow(row.getRowNum() + 1, update,
                            ingredient ? firstValue : null, defaults ? null : sellingValue,
                            ingredient ? null : firstValue, ingredient ? null : secondValue));
                } catch (NumberFormatException error) {
                    throw new BadRequestException("Dòng " + (row.getRowNum() + 1) + ": Vui lòng nhập giá hoặc tỷ lệ bằng số.");
                }
            }
            return updates;
        } catch (BadRequestException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new BadRequestException("Không thể đọc tệp Excel .xlsx.");
        }
    }

    public record ParsedRow(int rowNumber, PriceConfigUpdate update, BigDecimal purchasePrice,
                            BigDecimal sellingPrice, BigDecimal productionCost, BigDecimal profitPercent) {}

    private static String text(Cell cell) {
        if (cell == null) return "";
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (type) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> NumberToTextConverter.toText(cell.getNumericCellValue());
            case BLANK -> "";
            default -> throw new BadRequestException("Dòng " + (cell.getRowIndex() + 1) + ": Ô Excel không hợp lệ.");
        };
    }

    private static BigDecimal percentage(Cell cell, String value) {
        if (value.endsWith("%")) return number(value.substring(0, value.length() - 1).trim());
        BigDecimal percent = number(value);
        if (percent == null || cell == null || !cell.getCellStyle().getDataFormatString().contains("%")) return percent;
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return type == CellType.NUMERIC ? percent.movePointRight(2) : percent;
    }

    private static BigDecimal number(String value) {
        return value.isEmpty() ? null : new BigDecimal(value);
    }

    private static List<String> headers(ItemType type) {
        return type == ItemType.INGREDIENT ? INGREDIENT_HEADERS : VARIANT_HEADERS;
    }

    private static String sheetName(ItemType type) {
        return type == ItemType.INGREDIENT ? "Nguyên liệu" : "Mặt hàng";
    }
}
