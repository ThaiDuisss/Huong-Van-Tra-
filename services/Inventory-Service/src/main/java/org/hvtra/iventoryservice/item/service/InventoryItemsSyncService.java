package org.hvtra.iventoryservice.item.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.enums.InventoryItemType;
import org.hvtra.iventoryservice.domain.enums.InventoryStatus;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient.Entry;
import org.hvtra.iventoryservice.integration.catalog.client.CatalogClient.Creation;
import org.hvtra.iventoryservice.item.repository.InventoryItemRepository;
import org.hvtra.iventoryservice.shared.exception.BadRequestException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class InventoryItemsSyncService {
    private final CatalogClient catalog;
    private final InventoryItemRepository items;
    private final TransactionTemplate transactions;

    public record Gap(String target, Entry item, String conflict) {}
    public record Request(String target, UUID id, String type, UUID productId, BigDecimal quantity, BigDecimal sellingPrice,
                          BigDecimal costPrice, Integer ingredientType) {}

    private Entry fromInventory(InventoryItem item) {
        return new Entry(item.getReferenceId(), item.getItemType().name(), item.getReferenceCode(),
                item.getName(), item.getUnitId(), item.getStatus().name(), Boolean.TRUE.equals(item.getIsDeleted()));
    }

    private String key(Entry item) {
        return item.type() + ":" + item.id();
    }

    private String code(Entry item) {
        return item.type() + ":" + Objects.toString(item.code(), "").strip().toUpperCase(Locale.ROOT);
    }

    public List<Gap> preview() {
        var source = Objects.requireNonNull(catalog.inventoryItems());
        var stock = items.findAll().stream().filter(i -> i.getItemType() == InventoryItemType.INGREDIENT
                || i.getItemType() == InventoryItemType.PRODUCT_VARIANT).map(this::fromInventory).toList();
        List<Gap> gaps = new ArrayList<>();
        compare(source, stock, "INVENTORY", gaps);
        compare(stock, source, "CATALOG", gaps);
        return gaps;
    }

    private void compare(List<Entry> source, List<Entry> destination, String target, List<Gap> gaps) {
        var ids = destination.stream().map(this::key).collect(Collectors.toSet());
        var codes = destination.stream().map(this::code).collect(Collectors.toSet());
        var counts = source.stream().collect(Collectors.groupingBy(this::code, Collectors.counting()));
        for (Entry row : source) {
            if (row.deleted() || ids.contains(key(row))) continue;
            String conflict = null;
            if (row.code() == null || row.code().isBlank() || row.unitId() == null) {
                conflict = "Thiếu mã hoặc đơn vị";
            } else if (codes.contains(code(row)) || counts.get(code(row)) > 1) {
                conflict = "Trùng mã với ID khác";
            }
            gaps.add(new Gap(target, row, conflict));
        }
    }

    public void sync(Request request) {
        Gap gap = preview().stream().filter(g -> g.target().equals(request.target()) && g.item().id().equals(request.id())
                && g.item().type().equals(request.type()))
                .findFirst().orElseThrow(() -> new BadRequestException("Dữ liệu đã thay đổi, vui lòng tải lại"));
        if (gap.conflict() != null) throw new BadRequestException(gap.conflict());
        transactions.executeWithoutResult(tx -> apply(gap, request));
    }

    public record Result(UUID id, String type, boolean success, String error) {}

    public List<Result> bulk(List<Request> requests) {
        if (requests == null || requests.isEmpty() || requests.size() > 50) {
            throw new BadRequestException("Chọn từ 1 đến 50 dòng để đồng bộ");
        }
        Set<String> seen = new HashSet<>();
        for (Request request : requests) {
            if (request == null || request.id() == null || request.type() == null || request.target() == null
                    || !request.target().equals(requests.getFirst().target())
                    || !seen.add(request.type() + ":" + request.id())) {
                throw new BadRequestException("Danh sách phải cùng chiều, đủ thông tin và không trùng dòng");
            }
        }
        var gaps = preview().stream().filter(g -> g.target().equals(requests.getFirst().target()))
                .collect(Collectors.toMap(g -> key(g.item()), g -> g));
        List<Result> results = new ArrayList<>();
        for (Request request : requests) {
            Gap gap = gaps.get(request.type() + ":" + request.id());
            String error = gap == null ? "Dữ liệu đã thay đổi, vui lòng tải lại" : gap.conflict();
            if (error == null) {
                try {
                    transactions.executeWithoutResult(tx -> apply(gap, request));
                } catch (BadRequestException ex) {
                    error = ex.getMessage();
                } catch (RuntimeException ex) {
                    log.warn("Inventory sync failed for {} ({})", request.id(), ex.getClass().getSimpleName());
                    error = "Không thể xác nhận đồng bộ. Hãy tải lại để kiểm tra.";
                }
            }
            results.add(new Result(request.id(), request.type(), error == null, error));
        }
        return results;
    }

    private void apply(Gap gap, Request request) {
        Entry row = gap.item();
        var type = InventoryItemType.valueOf(row.type());
        var matches = items.findByItemTypeAndReferenceCode(type, row.code().strip());
        var existing = items.findByReferenceIdAndItemTypeForUpdate(row.id(), type);
        InventoryItem item;
        if ("INVENTORY".equals(gap.target())) {
            if (existing.isPresent()) {
                if (!Boolean.TRUE.equals(existing.get().getIsDeleted())) return;
                throw new BadRequestException("Bản ghi kho đã bị xóa");
            }
            if (!matches.isEmpty()) throw new BadRequestException("Mã đã được sử dụng");
            item = new InventoryItem();
            item.setItemType(type);
        } else {
            item = existing.orElseThrow(() -> new BadRequestException("Không tìm thấy mặt hàng kho"));
            if (!row.equals(fromInventory(item)) || matches.size() != 1) {
                throw new BadRequestException("Dữ liệu kho đã thay đổi");
            }
            row = catalog.createInventoryItem(new Creation(row, request.productId(), request.quantity(),
                    request.sellingPrice(), request.costPrice(), request.ingredientType()));
        }
        item.setReferenceId(row.id());
        item.setReferenceCode(row.code());
        item.setName(row.name());
        item.setUnitId(row.unitId());
        item.setStatus(InventoryStatus.valueOf(row.status()));
        items.saveAndFlush(item);
    }
}
