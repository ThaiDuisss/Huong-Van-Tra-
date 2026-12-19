package org.hvtra.catalog.service.impl;

import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.hvtra.catalog.dto.request.UnitRequest;
import org.hvtra.catalog.dto.response.PageResponse;
import org.hvtra.catalog.dto.response.UnitResponse;
import org.hvtra.catalog.dto.response.LookupResponse;
import org.hvtra.catalog.entity.Unit;
import org.hvtra.catalog.enums.Status;
import org.hvtra.catalog.importing.ImportStatus;
import org.hvtra.catalog.enums.UnitType;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.catalog.exception.ResourceNotFoundException;
import org.hvtra.catalog.mapper.UnitMapper;
import org.hvtra.catalog.repository.UnitRepository;
import org.hvtra.catalog.service.UnitService;
import org.hvtra.catalog.taste.TasteComposition;
import org.hvtra.catalog.util.ExcelExportHelper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.DefaultIndexedColorMap;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class UnitServiceImpl implements UnitService {
    private final UnitRepository repository;
    private final UnitMapper mapper;
    private final TasteComposition composition;

    public UnitServiceImpl(UnitRepository repository, UnitMapper mapper, TasteComposition composition) {
        this.repository = repository;
        this.mapper = mapper;
        this.composition = composition;
    }

    @Override
    public PageResponse<UnitResponse> findAll(String name, Status status, UnitType type, Pageable pageable) {
        Specification<Unit> spec = (root, query, cb) -> {
            Class<?> resultType = query.getResultType();
            if (!Long.class.equals(resultType) && !long.class.equals(resultType)) {
                root.fetch("baseUnit", JoinType.LEFT); // tên đơn vị gốc, không lazy-load từng dòng
            }
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("isDeleted"), false));
            if (name != null && !name.isBlank()) {
                predicates.add(cb.like(cb.lower(root.get("name")), "%" + name.toLowerCase() + "%"));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return PageResponse.from(repository.findAll(spec, pageable).map(mapper::toResponseWithBaseUnitName));
    }

    @Override
    public PageResponse<LookupResponse> lookup(String search, boolean baseOnly, List<UUID> ids, Pageable pageable) {
        if (ids != null && !ids.isEmpty()) {
            // Lấy tên theo id cho giá trị đã chọn sẵn trong dropdown
            List<LookupResponse> content = repository.findAllById(ids).stream()
                    .filter(u -> u.getStatus() == Status.ACTIVE && !Boolean.TRUE.equals(u.getIsDeleted()))
                    .map(u -> new LookupResponse(u.getId().toString(), u.getName()))
                    .toList();
            return new PageResponse<>(content, 0, content.size(), content.size(), 1, true, true);
        }
        Specification<Unit> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("isDeleted"), false));
            predicates.add(cb.equal(root.get("status"), Status.ACTIVE));
            if (baseOnly) {
                predicates.add(cb.isNull(root.get("baseUnit"))); // chỉ đơn vị gốc
            }

            if (search != null && !search.trim().isEmpty()) {
                String searchPattern = "%" + search.trim().toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), searchPattern),
                        cb.like(cb.lower(root.get("symbol")), searchPattern)
                ));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<Unit> page = repository.findAll(spec, pageable);

        return new PageResponse<>(
                page.getContent().stream()
                        .map(u -> new LookupResponse(u.getId().toString(), u.getName()))
                        .toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }

    @Override
    public List<UnitResponse> findAll() {
        return repository.findByIsDeletedFalse(Sort.by("name")).stream().map(mapper::toResponse).toList();
    }

    @Override
    public List<UnitResponse> findBases() {
        return repository.findByBaseUnitIsNullAndIsDeletedFalseAndStatus(Status.ACTIVE).stream()
                .map(mapper::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public UnitResponse create(UnitRequest request) {
        validateSymbol(request.symbol(), null);
        Unit unit = new Unit();
        Unit baseUnit = resolveBaseUnit(request, null);
        mapper.update(unit, request, baseUnit);
        return mapper.toResponse(repository.save(unit));
    }

    @Override
    @Transactional
    public UnitResponse update(UUID id, UnitRequest request) {
        lockComposition();
        validateSymbol(request.symbol(), id);
        Unit unit = get(id);
        validateDeactivation(unit, request.status());
        Unit baseUnit = resolveBaseUnit(request, unit);
        UUID previousBaseId = unit.getBaseUnit() == null ? null : unit.getBaseUnit().getId();
        BigDecimal rate = request.conversionRate() == null ? BigDecimal.ONE : request.conversionRate();
        boolean conversionChanged = unit.getType() != request.type()
                || !Objects.equals(previousBaseId, request.baseUnitId())
                || (baseUnit != null && rate.compareTo(unit.getConversionRate()) != 0);
        mapper.update(unit, request, baseUnit);
        Unit saved = repository.save(unit);
        if (conversionChanged) {
            updateComposition(Set.of(id));
        }
        return mapper.toResponse(saved);
    }

    private void validateSymbol(String symbol, UUID currentId) {
        if (symbol == null || symbol.isBlank()) {
            return;
        }
        String cleanSymbol = symbol.trim();
        boolean exists = currentId == null
                ? repository.existsBySymbolIgnoreCaseAndIsDeletedFalse(cleanSymbol)
                : repository.existsBySymbolIgnoreCaseAndIdNotAndIsDeletedFalse(cleanSymbol, currentId);
        if (exists) {
            throw new BadRequestException("Ký hiệu đơn vị '" + cleanSymbol + "' đã tồn tại trong hệ thống.");
        }
    }

    @Override
    @Transactional
    public UnitResponse updateStatus(UUID id, Status status) {
        Unit unit = get(id);
        if (unit.getStatus() != status) {
            validateDeactivation(unit, status);
            unit.setStatus(status);
        }
        return mapper.toResponse(unit);
    }

    private void validateDeactivation(Unit unit, Status status) {
        if (status != Status.INACTIVE || unit.getStatus() != Status.ACTIVE || unit.getBaseUnit() != null) {
            return;
        }
        var usage = repository.findUncoveredUsage(unit.getId());
        if (usage != null && usage.getTotal() > 0) {
            throw new BadRequestException("Không thể ngừng hoạt động đơn vị [" + unit.getName()
                    + "] vì đang được sử dụng bởi " + usage.getTotal() + " nguyên liệu (ví dụ "
                    + usage.getExampleName() + ") và không có đơn vị quy đổi khác.");
        }
    }

    private Unit get(UUID id) {
        Unit unit = repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Unit", id));
        if (Boolean.TRUE.equals(unit.getIsDeleted())) {
            throw new ResourceNotFoundException("Unit", id);
        }
        return unit;
    }

    /**
     * Resolve entity đơn vị gốc từ request.
     */
    private Unit resolveBaseUnit(UnitRequest request, Unit unit) {
        if (request.baseUnitId() != null) {
            if (request.conversionRate() == null || request.conversionRate().compareTo(new BigDecimal("0.0001")) < 0) {
                throw new BadRequestException("Tỷ lệ quy đổi phải lớn hơn hoặc bằng 0.0001");
            }
            Unit baseUnit = repository.findById(request.baseUnitId())
                    .orElseThrow(() -> new ResourceNotFoundException("Unit (base)", request.baseUnitId()));
            boolean retained = unit != null && unit.getBaseUnit() != null
                    && request.baseUnitId().equals(unit.getBaseUnit().getId());
            Set<UUID> visited = new HashSet<>();
            for (Unit current = baseUnit; current != null; current = current.getBaseUnit()) {
                if (Boolean.TRUE.equals(current.getIsDeleted()) || (!retained && current == baseUnit && current.getStatus() != Status.ACTIVE)) {
                    throw new BadRequestException("Đơn vị gốc đã ngừng hoạt động");
                }
                UUID currentId = current.getId();
                if (!visited.add(currentId) || (unit != null && unit.getId().equals(currentId))) {
                    throw new BadRequestException("Chuỗi quy đổi đơn vị không được có vòng lặp");
                }
            }
            return baseUnit;
        }
        return null;
    }

    @Override
    public Unit requireBaseUnit(UUID unitId) {
        Unit unit = get(unitId);
        if (unit.getStatus() != Status.ACTIVE) {
            throw new BadRequestException("Đơn vị đã ngừng hoạt động");
        }
        if (unit.getBaseUnit() != null) {
            throw new BadRequestException("Nguyên liệu chỉ được chọn đơn vị gốc (không có đơn vị cha)");
        }
        return unit;
    }

    @Override
    public Map<UUID, UUID> resolveRootUnitIds(Collection<UUID> unitIds) {
        if (unitIds == null || unitIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Unit> unitsById = repository.findByIsDeletedFalse(Sort.by("name")).stream()
                .filter(u -> u.getId() != null)
                .collect(Collectors.toMap(Unit::getId, Function.identity(), (a, b) -> a));
        Map<UUID, UUID> roots = new HashMap<>();
        for (UUID unitId : unitIds) {
            if (unitId == null || roots.containsKey(unitId)) {
                continue;
            }
            Unit current = unitsById.get(unitId);
            if (current == null) {
                continue;
            }
            Set<UUID> visited = new HashSet<>();
            while (current.getBaseUnit() != null && current.getBaseUnit().getId() != null
                    && visited.add(current.getId())) {
                Unit parent = unitsById.get(current.getBaseUnit().getId());
                if (parent == null) {
                    break;
                }
                current = parent;
            }
            roots.put(unitId, current.getId());
        }
        return roots;
    }

    @Override
    public List<UnitResponse> findAllByIds(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        return repository.findAllById(ids).stream()
                .filter(u -> !Boolean.TRUE.equals(u.getIsDeleted()))
                .map(mapper::toResponse)
                .toList();
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        lockComposition();
        Unit unit = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Unit", id));
        if (unit.getIsDeleted()) {
            throw new ResourceNotFoundException("Unit", id);
        }
        unit.setIsDeleted(true);
        repository.save(unit);
        updateComposition(Set.of(id));
    }

    private void lockComposition() {
        if (composition != null) {
            composition.lockWrites();
        }
    }

    private void updateComposition(Set<UUID> unitIds) {
        if (composition != null && !unitIds.isEmpty()) {
            composition.changedUnits(unitIds);
        }
    }

    @Override
    public byte[] exportToExcel(String search, Status status, UnitType type) {
        Specification<Unit> spec = (root, query, cb) -> {
            var predicates = new ArrayList<Predicate>();
            predicates.add(cb.equal(root.get("isDeleted"), false));
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("name")), pattern),
                        cb.like(cb.lower(root.get("symbol")), pattern)
                ));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        List<Unit> units = repository.findAll(spec, Sort.by("name"));

        try (Workbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            Sheet sheet = workbook.createSheet("Danh sách Đơn vị tính");
            ExcelExportHelper.ExportStyles styles = ExcelExportHelper.createExportStyles(workbook);

            String[] headers = {"STT", "Tên đơn vị", "Ký hiệu", "Phân loại", "Độ chính xác", "Trạng thái"};
            ExcelExportHelper.createReportHeader(sheet, styles, "BÁO CÁO DANH SÁCH ĐƠN VỊ TÍNH", headers);

            int rowIdx = 5;
            int stt = 1;
            for (var u : units) {
                Row row = sheet.createRow(rowIdx++);
                row.setHeightInPoints(22);
                
                Cell cellStt = row.createCell(1);
                cellStt.setCellValue(stt++);
                cellStt.setCellStyle(styles.centerStyle());
                
                Cell cellName = row.createCell(2);
                cellName.setCellValue(u.getName() != null ? u.getName() : "");
                cellName.setCellStyle(styles.textStyle());
                
                Cell cellSymbol = row.createCell(3);
                cellSymbol.setCellValue(u.getSymbol() != null ? u.getSymbol() : "");
                cellSymbol.setCellStyle(styles.centerStyle());
                
                Cell cellType = row.createCell(4);
                cellType.setCellValue(formatUnitType(u.getType()));
                cellType.setCellStyle(styles.centerStyle());
                
                Cell cellPrecision = row.createCell(5);
                cellPrecision.setCellValue(u.getPrecisionScale() != null ? u.getPrecisionScale() : 0);
                cellPrecision.setCellStyle(styles.centerStyle());
                
                Cell cellStatus = row.createCell(6);
                cellStatus.setCellValue(u.getStatus() == Status.ACTIVE ? "Đang hoạt động" : "Ngừng hoạt động");
                cellStatus.setCellStyle(styles.centerStyle());
            }

            ExcelExportHelper.finalizeSheet(sheet, headers.length, rowIdx);

            workbook.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Lỗi xuất file Excel đơn vị tính: " + e.getMessage(), e);
        }
    }

    @Override
    public byte[] getImportTemplate() {
        try (Workbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            buildImportInstructionSheet(workbook);
            buildImportDataEntrySheet(workbook);
            buildImportReferenceSheet(workbook);

            workbook.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Lỗi tạo file mẫu Excel đơn vị: " + e.getMessage(), e);
        }
    }

    private void buildImportInstructionSheet(Workbook workbook) {
        Sheet sheet = workbook.createSheet("Hướng dẫn");

        Font titleFont = workbook.createFont();
        titleFont.setBold(true);
        titleFont.setFontHeightInPoints((short) 14);
        CellStyle titleStyle = workbook.createCellStyle();
        titleStyle.setFont(titleFont);

        Font sectionFont = workbook.createFont();
        sectionFont.setBold(true);
        CellStyle sectionStyle = workbook.createCellStyle();
        sectionStyle.setFont(sectionFont);

        CellStyle textStyle = workbook.createCellStyle();

        String[] titleLines = {"HƯỚNG DẪN NHẬP ĐƠN VỊ TỪ EXCEL"};
        String[][] sections = {
                {
                        "1. Cấu trúc file",
                        "File gồm 3 sheet:",
                        "- \"Hướng dẫn\": sheet này, mô tả cách điền dữ liệu.",
                        "- \"Nhập đơn vị\": nhập dữ liệu đơn vị cần tạo, mỗi dòng là 1 đơn vị.",
                        "- \"Tham chiếu\": tra cứu ký hiệu và tên của các đơn vị hiện có để chọn làm đơn vị gốc."
                },
                {
                        "2. Cách điền sheet \"Nhập đơn vị\"",
                        "- Tên đơn vị (*): bắt buộc. Ví dụ: Kilogram, Lít, Cái.",
                        "- Ký hiệu (*): bắt buộc. Ví dụ: kg, l, cái.",
                        "- Phân loại (*): bắt buộc. Chọn một trong: Cân nặng, Thể tích, Đếm, Đóng gói.",
                        "- Độ chính xác: tùy chọn, từ 0-10 (mặc định 0).",
                        "- Đơn vị gốc: tùy chọn. Nếu chọn, phải nhập Tỉ lệ quy đổi (bỏ qua nếu là đơn vị gốc).",
                        "- Tỉ lệ quy đổi: tùy chọn. Ví dụ: 1000 (nếu gram so với kilogram). Bỏ qua nếu là đơn vị gốc.",
                        "- Trạng thái: \"Đang hoạt động\" hoặc \"Ngừng hoạt động\" (mặc định Đang hoạt động)."
                },
                {
                        "3. Sau khi tải file lên hệ thống",
                        "- Dữ liệu được phân tích thành bản nháp để bạn kiểm tra/sửa trực tiếp trên hệ thống trước khi gửi duyệt.",
                        "- Dữ liệu chỉ được ghi chính thức vào hệ thống sau khi quản lý duyệt."
                },
                {
                        "4. Lưu ý",
                        "- Không đổi tên các sheet, không đổi tên cột header ở dòng đầu tiên của sheet \"Nhập đơn vị\".",
                        "- Không xoá dòng header.",
                        "- Ký hiệu đơn vị phải duy nhất (không được trùng với các đơn vị đã tồn tại hoặc các dòng khác trong file)."
                }
        };

        int rowIdx = 0;
        for (String line : titleLines) {
            Row row = sheet.createRow(rowIdx++);
            row.setHeightInPoints(22);
            Cell cell = row.createCell(0);
            cell.setCellValue(line);
            cell.setCellStyle(titleStyle);
        }
        rowIdx++;

        for (String[] section : sections) {
            Row sectionRow = sheet.createRow(rowIdx++);
            Cell sectionCell = sectionRow.createCell(0);
            sectionCell.setCellValue(section[0]);
            sectionCell.setCellStyle(sectionStyle);
            for (int i = 1; i < section.length; i++) {
                Row row = sheet.createRow(rowIdx++);
                Cell cell = row.createCell(0);
                cell.setCellValue(section[i]);
                cell.setCellStyle(textStyle);
            }
            rowIdx++;
        }

        sheet.setColumnWidth(0, 100 * 256);
    }

    private CellStyle createGreenHeaderStyle(Workbook workbook) {
        Font headerFont = workbook.createFont();
        headerFont.setBold(true);
        headerFont.setColor(IndexedColors.WHITE.getIndex());
        CellStyle headerStyle = workbook.createCellStyle();
        headerStyle.setFont(headerFont);
        headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        if (headerStyle instanceof XSSFCellStyle xssfHeaderStyle) {
            xssfHeaderStyle.setFillForegroundColor(new XSSFColor(ExcelExportHelper.BRAND_GREEN_RGB, new DefaultIndexedColorMap()));
        }
        headerStyle.setAlignment(HorizontalAlignment.CENTER);
        headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        return headerStyle;
    }

    private void buildImportDataEntrySheet(Workbook workbook) {
        Sheet sheet = workbook.createSheet("Nhập đơn vị");
        CellStyle headerStyle = createGreenHeaderStyle(workbook);

        String[] headers = {"Tên đơn vị (*)", "Ký hiệu (*)", "Phân loại (*)", "Độ chính xác", "Đơn vị gốc", "Tỉ lệ quy đổi", "Trạng thái"};
        Row headerRow = sheet.createRow(0);
        headerRow.setHeightInPoints(22);
        for (int i = 0; i < headers.length; i++) {
            Cell cell = headerRow.createCell(i);
            cell.setCellValue(headers[i]);
            cell.setCellStyle(headerStyle);
        }

        Row row1 = sheet.createRow(1);
        row1.createCell(0).setCellValue("Kilogram");
        row1.createCell(1).setCellValue("kg");
        row1.createCell(2).setCellValue("Cân nặng");
        row1.createCell(3).setCellValue(3);
        row1.createCell(4).setCellValue("");
        row1.createCell(5).setCellValue("");
        row1.createCell(6).setCellValue("Đang hoạt động");

        Row row2 = sheet.createRow(2);
        row2.createCell(0).setCellValue("Gram");
        row2.createCell(1).setCellValue("g");
        row2.createCell(2).setCellValue("Cân nặng");
        row2.createCell(3).setCellValue(2);
        row2.createCell(4).setCellValue("kg");
        row2.createCell(5).setCellValue(1000);
        row2.createCell(6).setCellValue("Đang hoạt động");

        Row row3 = sheet.createRow(3);
        row3.createCell(0).setCellValue("Lít");
        row3.createCell(1).setCellValue("l");
        row3.createCell(2).setCellValue("Thể tích");
        row3.createCell(3).setCellValue(2);
        row3.createCell(4).setCellValue("");
        row3.createCell(5).setCellValue("");
        row3.createCell(6).setCellValue("Đang hoạt động");

        sheet.createFreezePane(0, 1);
        sheet.setAutoFilter(new CellRangeAddress(0, 3, 0, headers.length - 1));
        widenColumns(sheet, headers.length);
    }

    private void buildImportReferenceSheet(Workbook workbook) {
        Sheet sheet = workbook.createSheet("Tham chiếu");
        CellStyle headerStyle = createGreenHeaderStyle(workbook);

        String[] headers = {"Ký hiệu", "Tên đơn vị", "Đơn vị gốc"};
        Row headerRow = sheet.createRow(0);
        headerRow.setHeightInPoints(22);
        for (int i = 0; i < headers.length; i++) {
            Cell cell = headerRow.createCell(i);
            cell.setCellValue(headers[i]);
            cell.setCellStyle(headerStyle);
        }

        record UnitInfo(String symbol, String name, String isBase) {}

        List<UnitInfo> units = repository.findAll(Sort.by("symbol")).stream()
                .filter(u -> !Boolean.TRUE.equals(u.getIsDeleted()))
                .map(u -> new UnitInfo(u.getSymbol(), u.getName(), u.getBaseUnit() == null ? "Có" : "Không"))
                .toList();

        for (int i = 0; i < units.size(); i++) {
            Row row = sheet.createRow(i + 1);
            row.createCell(0).setCellValue(units.get(i).symbol());
            row.createCell(1).setCellValue(units.get(i).name());
            row.createCell(2).setCellValue(units.get(i).isBase());
        }

        sheet.createFreezePane(0, 1);
        widenColumns(sheet, headers.length);
    }

    private void widenColumns(Sheet sheet, int columnCount) {
        for (int i = 0; i < columnCount; i++) {
            try {
                sheet.autoSizeColumn(i);
                int width = sheet.getColumnWidth(i) + 3000;
                sheet.setColumnWidth(i, Math.min(Math.max(width, 4500), 18000));
            } catch (Exception ignored) {}
        }
    }

    @Override
    @Transactional
    public void importFromExcel(MultipartFile file) {
        try (Workbook workbook = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = workbook.getSheetAt(0);
            int rowCount = sheet.getPhysicalNumberOfRows();
            if (rowCount <= 1) {
                return;
            }

            int headerRowIndex = 0;
            for (int r = 0; r < Math.min(10, rowCount); r++) {
                Row rRow = sheet.getRow(r);
                if (rRow == null) continue;
                boolean hasMatch = false;
                for (int c = 0; c < rRow.getLastCellNum(); c++) {
                    String h = getCellValueAsString(rRow.getCell(c)).toLowerCase().trim();
                    String normalized = Normalizer.normalize(h, Normalizer.Form.NFD)
                            .replaceAll("\\p{M}", "");
                    if (normalized.contains("ten don vi") || normalized.contains("ky hieu") || normalized.contains("phan loai") || normalized.contains("unit name")) {
                        hasMatch = true;
                        break;
                    }
                }
                if (hasMatch) {
                    headerRowIndex = r;
                    break;
                }
            }

            Row headerRow = sheet.getRow(headerRowIndex);
            int colName = -1;
            int colSymbol = -1;
            int colType = -1;
            int colPrecision = -1;
            int colStatus = -1;

            if (headerRow != null) {
                for (int c = 0; c < headerRow.getLastCellNum(); c++) {
                    String h = getCellValueAsString(headerRow.getCell(c)).toLowerCase().trim();
                    String normalized = Normalizer.normalize(h, Normalizer.Form.NFD)
                            .replaceAll("\\p{M}", "");
                    if (normalized.contains("ten don vi") || (normalized.contains("don vi") && !normalized.contains("mau")) || normalized.contains("unit name")) {
                        colName = c;
                    } else if (normalized.contains("ky hieu") || normalized.contains("symbol")) {
                        colSymbol = c;
                    } else if (normalized.contains("phan loai") || normalized.contains("loai") || normalized.contains("type")) {
                        colType = c;
                    } else if (normalized.contains("do chinh xac") || normalized.contains("precision") || normalized.contains("scale")) {
                        colPrecision = c;
                    } else if (normalized.contains("trang thai") || normalized.contains("status")) {
                        colStatus = c;
                    }
                }
            }

            if (colName == -1) colName = 0;
            if (colSymbol == -1) colSymbol = 1;
            if (colType == -1) colType = 2;
            if (colPrecision == -1) colPrecision = 3;
            if (colStatus == -1) colStatus = 4;

            Set<String> seenSymbolsInFile = new HashSet<>();

            List<Unit> unitsToSave = new ArrayList<>();
            Set<UUID> existingUnitIds = new HashSet<>();
            lockComposition();

            for (int r = headerRowIndex + 1; r < rowCount; r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;

                String name = colName >= 0 ? getCellValueAsString(row.getCell(colName)) : "";
                String symbol = colSymbol >= 0 ? getCellValueAsString(row.getCell(colSymbol)) : "";
                String typeStr = colType >= 0 ? getCellValueAsString(row.getCell(colType)) : "";
                String precisionStr = colPrecision >= 0 ? getCellValueAsString(row.getCell(colPrecision)) : "";
                String statusStr = ImportStatus.normalize(colStatus >= 0 ? getCellValueAsString(row.getCell(colStatus)) : "");

                if (name.isBlank() && symbol.isBlank()) {
                    continue;
                }

                final int rowNum = r + 1;
                if (name.isBlank()) {
                    throw new BadRequestException("Dòng " + rowNum + ": Tên đơn vị không được để trống.");
                }
                if (symbol.isBlank()) {
                    throw new BadRequestException("Dòng " + rowNum + ": Ký hiệu đơn vị không được để trống.");
                }

                String cleanName = name.trim();
                String cleanSymbol = symbol.trim();
                String symbolKey = cleanSymbol.toLowerCase();

                if (seenSymbolsInFile.contains(symbolKey)) {
                    throw new BadRequestException("Dòng " + rowNum + ": Ký hiệu đơn vị '" + cleanSymbol + "' bị trùng lặp trong file excel.");
                }
                seenSymbolsInFile.add(symbolKey);

                UnitType type = parseUnitType(typeStr);

                int precision = 0;
                if (!precisionStr.isBlank()) {
                    try {
                        precision = Math.max(0, Math.min(10, (int) Double.parseDouble(precisionStr)));
                    } catch (Exception ignored) {}
                }

                Status status = ImportStatus.parse(statusStr);
                if (status == null) {
                    throw new BadRequestException("Dòng " + rowNum + ": " + ImportStatus.ERROR);
                }

                Optional<Unit> existingBySymbol = repository.findBySymbolIgnoreCaseAndIsDeletedFalse(cleanSymbol);
                Optional<Unit> existingByName = repository.findByNameIgnoreCaseAndIsDeletedFalse(cleanName);

                Unit unit;
                if (existingBySymbol.isPresent()) {
                    unit = existingBySymbol.get();
                    unit.setIsDeleted(false);
                } else if (existingByName.isPresent()) {
                    unit = existingByName.get();
                    unit.setIsDeleted(false);
                } else {
                    unit = new Unit();
                    unit.setConversionRate(BigDecimal.ONE);
                }

                if (unit.getId() != null && unit.getType() != type) {
                    existingUnitIds.add(unit.getId());
                }
                unit.setName(cleanName);
                unit.setSymbol(cleanSymbol);
                unit.setType(type);
                unit.setPrecisionScale(precision);
                if (!statusStr.isBlank() || unit.getId() == null) {
                    validateDeactivation(unit, status);
            unit.setStatus(status);
                }
                unitsToSave.add(unit);
            }

            if (!unitsToSave.isEmpty()) {
                repository.saveAll(unitsToSave);
                updateComposition(existingUnitIds);
            }
        } catch (Exception e) {
            if (e instanceof BadRequestException) {
                throw (BadRequestException) e;
            }
            throw new RuntimeException("Lỗi nhập dữ liệu từ Excel: " + e.getMessage(), e);
        }
    }

    private String formatUnitType(UnitType type) {
        if (type == null) return "Đếm";
        return switch (type) {
            case PACKAGING -> "Đóng gói";
            case WEIGHT -> "Khối lượng";
            case VOLUME -> "Thể tích";
            case COUNT -> "Đếm";
        };
    }

    private UnitType parseUnitType(String typeStr) {
        if (typeStr == null || typeStr.isBlank()) return UnitType.COUNT;
        String lower = typeStr.trim().toLowerCase();
        if (lower.contains("khối lượng") || lower.contains("weight")) {
            return UnitType.WEIGHT;
        }
        if (lower.contains("thể tích") || lower.contains("volume")) {
            return UnitType.VOLUME;
        }
        if (lower.contains("đóng gói") || lower.contains("packaging")) {
            return UnitType.VOLUME;
        }
        return UnitType.COUNT;
    }

    private String getCellValueAsString(Cell cell) {
        if (cell == null) return "";
        switch (cell.getCellType()) {
            case STRING:
                return cell.getStringCellValue().trim();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    return cell.getDateCellValue().toString();
                }
                double val = cell.getNumericCellValue();
                if (val == (long) val) {
                    return String.format("%d", (long) val);
                } else {
                    return String.format("%s", val);
                }
            case BOOLEAN:
                return String.valueOf(cell.getBooleanCellValue());
            case FORMULA:
                try {
                    return cell.getStringCellValue().trim();
                } catch (Exception e) {
                    return "";
                }
            default:
                return "";
        }
    }
}
