package org.hvtra.catalog.repository;

import lombok.RequiredArgsConstructor;
import org.hvtra.catalog.entity.Ingredient;
import org.hvtra.catalog.entity.PriceConfig;
import org.hvtra.catalog.entity.ProductVariant;
import org.hvtra.catalog.exception.BadRequestException;
import org.hvtra.commonservice.common_core.domain.entity.BaseEntity;
import org.springframework.data.domain.AuditorAware;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hvtra.catalog.importing.commercial.CommercialImportCodec.bytes;

@Repository
@RequiredArgsConstructor
public class PriceConfigBatchRepository {
    private final JdbcTemplate jdbc;
    private final AuditorAware<UUID> auditor;

    public Batch newBatch() {
        return new Batch(bytes(auditor.getCurrentAuditor().orElse(null)));
    }

    public void execute(Batch batch) {
        batch.statements.forEach((sql, args) -> {
            for (int count : jdbc.batchUpdate(sql, args)) {
                if (count != 1 && count != Statement.SUCCESS_NO_INFO) {
                    throw new BadRequestException("Dữ liệu giá đã thay đổi. Vui lòng tải lại danh sách.");
                }
            }
        });
    }

    public static final class Batch {
        private final Map<String, List<Object[]>> statements = new LinkedHashMap<>();
        private final byte[] actor;

        private Batch(byte[] actor) {
            this.actor = actor;
        }

        public void ingredient(Ingredient item, BigDecimal purchase, BigDecimal selling) {
            prices("ingredients", item, "purchase_price_per_unit", changed(item.getPurchasePricePerUnit(), purchase),
                    "retail_price_per_unit", changed(item.getRetailPricePerUnit(), selling));
        }

        public void variant(ProductVariant item, BigDecimal cost, BigDecimal selling) {
            prices("product_variants", item, "cost_price", changed(item.getCostPrice(), cost),
                    "selling_price", changed(item.getSellingPrice(), selling));
        }

        private void prices(String table, BaseEntity item, String firstColumn, BigDecimal first,
                            String secondColumn, BigDecimal second) {
            if (first == null && second == null) return;
            List<Object> args = new ArrayList<>();
            String sql = "update " + table + " set " + assignments(firstColumn, first, secondColumn, second, args)
                    + ", updated_at = current_timestamp(6), updated_by = coalesce(?, updated_by), version = coalesce(version, 0) + 1"
                    + " where id = ? and is_deleted = false and coalesce(version, 0) = ?";
            args.add(actor);
            args.add(bytes(item.getId()));
            args.add(item.getVersion());
            add(sql, args.toArray());
        }

        public void config(PriceConfig config, BigDecimal production, BigDecimal profit) {
            BigDecimal cost = changed(config.getProductionCost(), production);
            BigDecimal percent = changed(config.getProfitPercent(), profit);
            if (cost == null && percent == null) return;
            List<Object> args = new ArrayList<>();
            String sql = "update price_config set " + assignments("production_cost", cost, "profit_percent", percent, args)
                    + " where id = ? and product_variant_id " + (config.getProductVariantId() == null ? "is null" : "= ?");
            args.add(bytes(config.getId()));
            if (config.getProductVariantId() != null) args.add(bytes(config.getProductVariantId()));
            add(sql, args.toArray());
        }

        public void insert(UUID variantId, BigDecimal production, BigDecimal profit) {
            add("insert into price_config (id, product_variant_id, production_cost, profit_percent) values (?, ?, ?, ?)",
                    bytes(UUID.randomUUID()), bytes(variantId), production, profit);
        }

        public void delete(PriceConfig config) {
            add("delete from price_config where id = ? and product_variant_id = ?",
                    bytes(config.getId()), bytes(config.getProductVariantId()));
        }

        private void add(String sql, Object... args) {
            statements.computeIfAbsent(sql, ignored -> new ArrayList<>()).add(args);
        }

        private static BigDecimal changed(BigDecimal oldValue, BigDecimal value) {
            return value == null || (oldValue != null && value.compareTo(oldValue) == 0) ? null : value;
        }

        private static String assignments(String firstColumn, BigDecimal first, String secondColumn,
                                          BigDecimal second, List<Object> args) {
            List<String> columns = new ArrayList<>(2);
            if (first != null) {
                columns.add(firstColumn + " = ?");
                args.add(first);
            }
            if (second != null) {
                columns.add(secondColumn + " = ?");
                args.add(second);
            }
            return String.join(", ", columns);
        }
    }
}
