package org.hvtra.catalog.config;

import org.hvtra.commonservice.common_core.config.BaseSecurityConfig;
import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Phân quyền theo URL của Catalog. Chỉ khai báo thao tác ghi / xuất file: các API đọc (GET, POST .../batch,
 * lookup, pricing-quote) vẫn mở cho mọi người đã xác thực vì POS và các màn khác đọc danh mục. Đường dẫn
 * {@code /internal/catalog/**} (Feign giữa các service) không khớp luật nào nên vẫn đi qua {@code anyRequest()}.
 */
@Configuration
public class CatalogSecurityConfig extends BaseSecurityConfig {

    /** Sản phẩm, biến thể, BOM, nhóm hàng, đơn vị tính, lô import Excel. */
    static final String[] CATALOG_EDITOR_ROLES = Role.names(Role.SUPER_ADMIN, Role.MANAGER, Role.INVENTORY_STAFF);
    /** Nguyên liệu và nhà cung cấp: thêm QC. */
    static final String[] MATERIAL_EDITOR_ROLES =
            Role.names(Role.SUPER_ADMIN, Role.MANAGER, Role.INVENTORY_STAFF, Role.QC);
    /** Duyệt / từ chối lô import, cấu hình giá. */
    static final String[] APPROVER_ROLES = Role.names(Role.SUPER_ADMIN, Role.MANAGER);
    /** Cấu hình số lượng có thể bán và ngưỡng sản xuất. */
    static final String[] SUPER_ADMIN_ROLES = Role.names(Role.SUPER_ADMIN);

    private static final String PRODUCTS = "/api/catalog/products";
    private static final String VARIANTS = "/api/catalog/product-variants";
    private static final String CATEGORIES = "/api/catalog/categories";
    private static final String UNITS = "/api/catalog/units";
    private static final String INGREDIENTS = "/api/catalog/ingredients";
    private static final String SUPPLIERS = "/api/catalog/suppliers";
    private static final String IMPORT_BATCHES = "/api/catalog/import-batches";

    @Bean
    protected SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return super.securityFilterChain(http);
    }

    @Override
    protected void authorizeRequests(
            AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        auth.requestMatchers("/api/catalog/price-config", "/api/catalog/price-config/**")
                .hasAnyRole(APPROVER_ROLES);

        // Số lượng có thể bán / ngưỡng sản xuất: chỉ SUPER_ADMIN (controller cũng kiểm tra lại)
        auth.requestMatchers(HttpMethod.PATCH, VARIANTS + "/*/sellable-config")
                .hasAnyRole(SUPER_ADMIN_ROLES);

        // Sản phẩm, biến thể (kèm BOM trong payload), nhóm hàng, đơn vị tính: thêm / sửa / xóa / đổi trạng thái / xuất
        auth.requestMatchers(HttpMethod.POST, PRODUCTS, PRODUCTS + "/*/variants", CATEGORIES, UNITS, UNITS + "/import")
                .hasAnyRole(CATALOG_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.PUT, PRODUCTS + "/*", VARIANTS + "/*", CATEGORIES + "/*", UNITS + "/*")
                .hasAnyRole(CATALOG_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.PATCH,
                        PRODUCTS + "/*/status", VARIANTS + "/*/status", CATEGORIES + "/*/status", UNITS + "/*/status")
                .hasAnyRole(CATALOG_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.DELETE, PRODUCTS + "/*", VARIANTS + "/*", CATEGORIES + "/*", UNITS + "/*")
                .hasAnyRole(CATALOG_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.GET, PRODUCTS + "/export", VARIANTS + "/export", UNITS + "/export")
                .hasAnyRole(CATALOG_EDITOR_ROLES);

        // Nguyên liệu, nhà cung cấp: thêm QC
        auth.requestMatchers(HttpMethod.POST, INGREDIENTS, SUPPLIERS)
                .hasAnyRole(MATERIAL_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.PUT, INGREDIENTS + "/*", SUPPLIERS + "/*")
                .hasAnyRole(MATERIAL_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.PATCH, INGREDIENTS + "/*/status", SUPPLIERS + "/*/status")
                .hasAnyRole(MATERIAL_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.DELETE, INGREDIENTS + "/*", SUPPLIERS + "/*")
                .hasAnyRole(MATERIAL_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.GET, INGREDIENTS + "/export")
                .hasAnyRole(MATERIAL_EDITOR_ROLES);

        // Lô import Excel: duyệt / từ chối chỉ ADMIN và MANAGER; tải lên, sửa dòng, gửi duyệt, xóa thêm thủ kho
        auth.requestMatchers(HttpMethod.POST, IMPORT_BATCHES + "/*/approve", IMPORT_BATCHES + "/*/reject")
                .hasAnyRole(APPROVER_ROLES);
        auth.requestMatchers(HttpMethod.POST,
                        IMPORT_BATCHES, IMPORT_BATCHES + "/preview", IMPORT_BATCHES + "/draft",
                        IMPORT_BATCHES + "/*/submit")
                .hasAnyRole(CATALOG_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.PUT, IMPORT_BATCHES + "/*/items/*")
                .hasAnyRole(CATALOG_EDITOR_ROLES);
        auth.requestMatchers(HttpMethod.DELETE, IMPORT_BATCHES + "/*", IMPORT_BATCHES + "/*/items/*")
                .hasAnyRole(CATALOG_EDITOR_ROLES);
    }
}
