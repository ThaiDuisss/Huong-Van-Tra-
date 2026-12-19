package org.hvtra.orderservice.service.impl;

import org.hvtra.orderservice.service.OrderCancellationService;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.orderservice.client.CatalogClient;
import org.hvtra.orderservice.client.IdentityUserClient;
import org.hvtra.orderservice.client.InventoryClient;
import org.hvtra.orderservice.client.PaymentClient;
import org.hvtra.orderservice.controller.OrderController;
import org.hvtra.orderservice.controller.OrderCustomBundleController;
import org.hvtra.orderservice.controller.PosCashierRequestAdvice;
import org.hvtra.orderservice.domain.entity.Order;
import org.hvtra.orderservice.domain.entity.OrderItem;
import org.hvtra.orderservice.domain.enums.OrderStatus;
import org.hvtra.orderservice.domain.enums.PaymentStatus;
import org.hvtra.orderservice.dto.response.TopSalesStaffReportResponse;
import org.hvtra.orderservice.dto.event.PaymentOrderEventPayload;
import org.hvtra.orderservice.dto.request.CancelOrderRequest;
import org.hvtra.orderservice.exception.InvalidOrderStatusException;
import org.hvtra.orderservice.outbox.service.OrderOutboxPublisher;
import org.hvtra.orderservice.repository.OrderRepository;
import org.hvtra.orderservice.repository.OrderStatisticReportQueryRepository;
import org.hvtra.orderservice.repository.OrderStatusHistoryRepository;
import org.hvtra.orderservice.service.OrderInventoryReservationService;
import org.hvtra.orderservice.service.OrderCustomerService;
import org.hvtra.orderservice.service.OrderPaymentSagaService;
import org.hvtra.orderservice.service.helper.OrderAmountCalculator;
import org.hvtra.orderservice.service.helper.OrderCodeGenerator;
import org.hvtra.orderservice.service.helper.OrderDateTimeHelper;
import org.hvtra.orderservice.service.mapper.OrderItemMapper;
import org.hvtra.orderservice.service.mapper.OrderMapper;
import org.hvtra.orderservice.service.query.OrderQueryCriteriaBuilder;
import org.hvtra.orderservice.service.support.CustomerSnapshotResolver;
import org.hvtra.orderservice.service.support.OrderCheckoutPaymentProcessor;
import org.hvtra.orderservice.service.support.OrderBackorderSupport;
import org.hvtra.orderservice.service.support.OrderCustomBundleSupport;
import org.hvtra.orderservice.service.support.OrderResponseAssembler;
import org.hvtra.orderservice.service.support.OrderStatusHistoryReader;
import org.hvtra.orderservice.service.support.OrderStatusHistoryWriter;
import org.hvtra.orderservice.service.support.PosCashierResolver;
import org.hvtra.orderservice.service.support.ProductSnapshotResolver;
import org.hvtra.orderservice.service.validator.OrderValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real HTTP argument binding, facade, mappers, entities, Spring Data and report JPQL on isolated H2.
 * Only external collaborators (Identity, Catalog, Payment and Inventory) are simulated. */
@DataJpaTest(showSql = false, properties = {
        "spring.datasource.url=jdbc:h2:mem:sales_reports_regression;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.flyway.enabled=false", "spring.sql.init.mode=never",
        "storage.initialization.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop",
        "logging.level.org.hibernate.SQL=OFF"
})
@ContextConfiguration(classes = SalesReportsPersistenceRegressionTest.JpaConfiguration.class)
class SalesReportsPersistenceRegressionTest {
    @Configuration(proxyBeanMethods = false)
    @EntityScan(basePackageClasses = Order.class)
    @EnableJpaRepositories(basePackageClasses = OrderRepository.class)
    static class JpaConfiguration {}

    private static final UUID A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID VARIANT = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 18);
    @Autowired EntityManager em;
    @Autowired OrderRepository orders;
    @Autowired OrderStatusHistoryRepository histories;
    private final OrderDateTimeHelper dates = new OrderDateTimeHelper();
    private IdentityUserClient identity;
    private OrderCheckoutPaymentProcessor checkout;
    private OrderCustomBundleSupport bundles;
    private OrderInventoryReservationService inventoryReservations;
    private OrderStatisticReportServiceImpl reports;
    private OrderServiceImpl facade;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        identity = mock(IdentityUserClient.class);
        when(identity.findBySubjects(anyList())).thenAnswer(call -> {
            String subject = ((List<String>) call.getArgument(0)).getFirst();
            return List.of(new IdentityUserClient.UserBrief(subject, "Nhan Vien POS", "pos", null));
        });
        authenticate(A);
        var amounts = new OrderAmountCalculator();
        var itemMapper = new OrderItemMapper();
        var mapper = new OrderMapper(itemMapper, amounts, dates);
        var responses = new OrderResponseAssembler(mock(PaymentClient.class), mapper, amounts,
                mock(OrderStatusHistoryReader.class));
        var codes = mock(OrderCodeGenerator.class);
        when(codes.generateOrderCode()).thenAnswer(call -> "REG-" + UUID.randomUUID());
        var products = mock(ProductSnapshotResolver.class);
        when(products.resolvePosView(VARIANT)).thenReturn(new CatalogClient.ProductVariantPosViewResponse(
                VARIANT, VARIANT, "TEA-100G", "Tea", "100g", "Tea", new BigDecimal("180000"), BigDecimal.ZERO, null));
        checkout = mock(OrderCheckoutPaymentProcessor.class);
        var history = new OrderStatusHistoryWriter(histories);
        var customers = mock(CustomerSnapshotResolver.class);
        inventoryReservations = mock(OrderInventoryReservationService.class);
        bundles = mock(OrderCustomBundleSupport.class);
        var draft = new OrderDraftServiceImpl(orders, mapper, itemMapper, new OrderValidator(), amounts, codes,
                dates, history, customers, products, inventoryReservations, responses, checkout, bundles);
        var today = new TodaySalesServiceImpl(orders, new OrderQueryCriteriaBuilder(dates), dates, amounts, responses);
        facade = new OrderServiceImpl(orders, histories, products, null, null, null, null, null, null,
                draft, null, null, checkout, null, itemMapper, today,
                new OrderCancellationServiceImpl(orders, new OrderValidator(), history, responses,
                        mock(PaymentClient.class), inventoryReservations, mock(OrderBackorderSupport.class)));
        var bundleService = new OrderCustomBundleServiceImpl(orders, mapper, new OrderValidator(), amounts,
                codes, dates, history, customers, responses, bundles, null, null);
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(facade, null, null, null, null),
                        new OrderCustomBundleController(bundleService))
                .setControllerAdvice(new PosCashierRequestAdvice(new PosCashierResolver(identity))).build();
        reports = new OrderStatisticReportServiceImpl(new OrderStatisticReportQueryRepository(em), dates);
    }

    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    @ParameterizedTest @ValueSource(strings = {"CASH", "BANK_TRANSFER"})
    void authenticatedSellerSurvivesRealDraftMappingAndCheckoutByAnotherEmployee(String method) throws Exception {
        UUID id = addRegular(null, null);
        em.flush(); em.clear();
        Order draft = orders.findById(id).orElseThrow();
        assertEquals(A, draft.getCashierId());
        assertEquals("Nhan Vien POS", draft.getCashierNameSnapshot());
        authenticate(B);
        when(checkout.checkoutPayment(any(), eq(method), any(), any())).thenAnswer(call -> {
            Order order = call.getArgument(0);
            order.setStatus("CASH".equals(method) ? OrderStatus.COMPLETED : OrderStatus.PENDING_PAYMENT);
            order.setPaymentStatus("CASH".equals(method) ? PaymentStatus.PAID : PaymentStatus.WAITING_PAYMENT);
            return null;
        });
        mvc.perform(post("/api/orders/pos/" + id + "/checkout").contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentMethod\":\"" + method + "\",\"paidAmount\":180000}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cashierId").value(A.toString()))
                .andExpect(jsonPath("$.cashierName").value("Nhan Vien POS"));
        em.flush(); em.clear();
        assertEquals(A, orders.findById(id).orElseThrow().getCashierId());
        verify(identity, times(1)).findBySubjects(List.of(A.toString()));
    }

    @Test void sharedManualAndAiAddHandlerOverridesSpoofedIdentityAndPreservesExistingSeller() throws Exception {
        UUID id = addRegular(null, B);
        authenticate(B);
        addRegular(id, B);
        em.flush(); em.clear();
        Order saved = orders.findById(id).orElseThrow();
        assertEquals(A, saved.getCashierId());
        assertEquals("Nhan Vien POS", saved.getCashierNameSnapshot());
        assertEquals(0, saved.getItems().getFirst().getQuantity().compareTo(new BigDecimal("2")));
        verify(identity, times(1)).findBySubjects(anyList());
    }

    @ParameterizedTest @ValueSource(strings = {"CASH", "DEPOSIT"})
    void mainPosCheckoutCannotReplacePersistedSellerWithClientIdentity(String kind) throws Exception {
        UUID id = addRegular(null, null);
        authenticate(B);
        when(checkout.checkoutPayment(any(), anyString(), any(), any())).thenReturn(null);
        when(checkout.checkoutBackorderPayment(any(), anyString(), any(), any(), any())).thenReturn(null);
        mvc.perform(post("/api/orders/pos/checkout").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"" + id + "\",\"paymentMethod\":\"CASH\","
                                + "\"cashierId\":\"" + VARIANT + "\",\"cashierNameSnapshot\":\"Forged seller\","
                                + (kind.equals("DEPOSIT") ? "\"depositAmount\":60000," : "")
                                + "\"items\":[{\"productVariantId\":\"" + VARIANT + "\",\"quantity\":1}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cashierId").value(A.toString()))
                .andExpect(jsonPath("$.cashierName").value("Nhan Vien POS"));
        em.flush(); em.clear();
        assertEquals(A, orders.findById(id).orElseThrow().getCashierId());
        assertTrue(histories.findAll().stream().anyMatch(history -> history.getToStatus() == OrderStatus.PENDING_PAYMENT
                && B.equals(history.getChangedBy())));
        if (kind.equals("DEPOSIT")) verify(checkout).checkoutBackorderPayment(any(), eq("CASH"), any(), eq(B), eq(new BigDecimal("60000")));
        else verify(checkout).checkoutPayment(any(), eq("CASH"), any(), eq(B));
    }

    @Test void simultaneousInvoicesAndSameNameEmployeesKeepSeparateStableIds() throws Exception {
        UUID first = addRegular(null, null);
        authenticate(B);
        UUID second = addRegular(null, null);
        em.flush(); em.clear();
        assertNotEquals(first, second);
        assertEquals(A, orders.findById(first).orElseThrow().getCashierId());
        assertEquals(B, orders.findById(second).orElseThrow().getCashierId());
    }

    @ParameterizedTest @ValueSource(strings = {"CALLBACK", "ASYNC_WITHOUT_USER", "ASYNC_SYSTEM_USER"})
    void paymentCompletionAndDuplicateEventsPreservePersistedCashier(String actor) {
        Order order = sale(A, "Original seller", "180000", dates.today(), OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        order.addItem(item("180000"));
        em.flush();
        UUID id = order.getId();
        em.clear();
        if (actor.equals("ASYNC_WITHOUT_USER")) SecurityContextHolder.clearContext();
        else if (actor.equals("ASYNC_SYSTEM_USER")) {
            var system = new InternalUserPrincipal("service:payment", "payment", "isolated-test", Set.of("SYSTEM"), "test");
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(system, null, List.of()));
        } else authenticate(B);
        var sagas = mock(OrderPaymentSagaService.class);
        when(sagas.completePaymentSaga(any(), any(), any())).thenReturn(UUID.randomUUID());
        var events = new OrderPaymentEventServiceImpl(orders, mock(OrderCustomerService.class),
                mock(OrderOutboxPublisher.class), sagas, new OrderValidator(),
                new OrderAmountCalculator(), new OrderStatusHistoryWriter(histories), mock(OrderResponseAssembler.class),
                mock(CatalogClient.class), mock(InventoryClient.class), mock(OrderBackorderSupport.class), dates);
        var event = new PaymentOrderEventPayload();
        event.setEventId(UUID.randomUUID().toString()); event.setEventType("PAYMENT_SUCCEEDED");
        event.setOrderId(id.toString()); event.setAmountPaid(new BigDecimal("180000"));
        event.setPaymentMethod("BANK_TRANSFER"); event.setPaymentStatus("PAID");
        if (actor.equals("CALLBACK")) events.handlePaymentSucceeded(event);
        else events.handlePaymentEvent(event);
        events.handlePaymentEvent(event);
        em.flush(); em.clear();
        Order saved = orders.findById(id).orElseThrow();
        assertEquals(A, saved.getCashierId()); assertEquals("Original seller", saved.getCashierNameSnapshot());
        assertEquals(PaymentStatus.PAID, saved.getPaymentStatus());
        verifyNoInteractions(identity);
    }

    @Test void newBundleDraftUsesAuthenticatedSellerWithRealMapperAndPersistence() throws Exception {
        when(bundles.customBundleVariant()).thenReturn(new OrderCustomBundleSupport.CatalogVariant(
                VARIANT, "CUSTOM-BUNDLE", "Tra dong theo yeu cau", "Bundle"));
        when(bundles.price(anyList())).thenReturn(new OrderCustomBundleSupport.PricedBundle(
                List.of(), new BigDecimal("120000"), List.of()));
        mvc.perform(post("/api/orders/pos/draft/bundle-items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cashierId\":\"" + B + "\",\"cashierNameSnapshot\":\"Forged\","
                                + "\"customerId\":\"" + B + "\",\"lines\":[{\"ingredientId\":\"" + VARIANT + "\",\"quantity\":1}]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.cashierId").value(A.toString()))
                .andExpect(jsonPath("$.cashierName").value("Nhan Vien POS"));
        em.flush(); em.clear();
        assertEquals(A, orders.findAll().getFirst().getCashierId());
    }

    @Test void paid180And120ExcludeUnpaid450WithoutItemJoinInflation() {
        Order first = sale(A, "Nhan Vien POS", "180000", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        first.addItem(item("90000")); first.addItem(item("90000"));
        sale(A, "Nhan Vien POS", "120000", DAY, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID).addItem(item("120000"));
        sale(A, "Nhan Vien POS", "450000", DAY, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        sale(A, "Nhan Vien POS", "450000", DAY, OrderStatus.CANCELLED, PaymentStatus.UNPAID);
        em.flush(); em.clear();
        var result = report("revenue", 10);
        assertEquals(2, result.getTotalOrders()); money("300000", result.getTotalRevenue());
        money("150000", result.getAverageOrderValue()); money("3", result.getTotalItemsSold());
        assertEquals(1, result.getTotalStaff());
        var row = result.getRows().getFirst();
        assertEquals(A, row.getCashierId()); assertEquals("Nhan Vien POS", row.getCashierName());
        assertEquals(2, row.getOrderCount()); money("150000", row.getAverageOrderValue());
    }

    @Test void sevenPaidOrdersTotal1075000() {
        for (String amount : List.of("180000", "120000", "150000", "100000", "125000", "200000", "200000"))
            sale(A, "Nhan Vien POS", amount, DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        var result = report("revenue", 10);
        assertEquals(7, result.getTotalOrders()); money("1075000", result.getTotalRevenue());
        assertEquals("Nhan Vien POS", result.getRows().getFirst().getCashierName());
    }

    @Test void rankingTopTenAndTiesKeepWholePeriodKpisAndSeparateSameNames() {
        sale(A, "Same name", "400", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        sale(B, "Same name", "150", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        sale(B, "Same name", "150", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        assertEquals(A, report("revenue", 1).getRows().getFirst().getCashierId());
        var byOrders = report("orders", 1);
        assertEquals(B, byOrders.getRows().getFirst().getCashierId());
        assertEquals(3, byOrders.getTotalOrders()); money("700", byOrders.getTotalRevenue());
        for (int n = 3; n <= 12; n++)
            sale(new UUID(0, n), "Same name", "10", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        var topTen = report("revenue", 10);
        assertEquals(10, topTen.getRows().size()); assertEquals(12, topTen.getTotalStaff());
        assertEquals(13, topTen.getTotalOrders()); money("800", topTen.getTotalRevenue());
        assertEquals(new UUID(0, 3), topTen.getRows().get(2).getCashierId());
    }

    @Test void adminReportDoesNotRewriteHistoricalMissingCashierOrNameOrResolveDirectory() {
        sale(null, null, "100", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        sale(A, null, "200", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
        authenticate(B, "SUPER_ADMIN");
        var result = report("revenue", 10);
        assertEquals(2, result.getRows().size());
        assertTrue(result.getRows().stream().anyMatch(row -> row.getCashierId() == null));
        assertTrue(result.getRows().stream().allMatch(row -> row.getCashierName() == null));
        assertTrue(result.getRows().stream().noneMatch(row -> B.equals(row.getCashierId())));
        verifyNoInteractions(identity);
    }

    @Test void renamedOrDisabledEmployeeKeepsStoredNameAndRefundsKeepGrossRevenue() {
        sale(A, "Original seller", "180000", DAY, OrderStatus.COMPLETED, PaymentStatus.PARTIALLY_REFUNDED);
        sale(A, "Original seller", "120000", DAY, OrderStatus.COMPLETED, PaymentStatus.REFUNDED);
        doReturn(List.of()).when(identity).findBySubjects(anyList());
        var result = report("revenue", 10);
        money("300000", result.getTotalRevenue()); assertEquals(2, result.getTotalRefundedOrders());
        assertEquals("Original seller", result.getRows().getFirst().getCashierName());
        verifyNoInteractions(identity);
    }

    @Test void vietnamDayAndMonthBoundariesAreIndependentOfJvmTimezone() {
        TimeZone previous = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            assertEquals(Instant.parse("2026-11-30T17:00:00Z"), dates.startOfDay(LocalDate.of(2026, 12, 1)));
            Order before = sale(A, "POS", "1", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
            setCreatedAt(before, Instant.parse("2026-11-30T16:59:59Z"));
            Order start = sale(A, "POS", "2", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
            setCreatedAt(start, Instant.parse("2026-11-30T17:00:00Z"));
            Order last = sale(A, "POS", "4", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
            setCreatedAt(last, Instant.parse("2026-12-31T16:59:59Z"));
            Order next = sale(A, "POS", "8", DAY, OrderStatus.COMPLETED, PaymentStatus.PAID);
            setCreatedAt(next, Instant.parse("2026-12-31T17:00:00Z"));
            var december = reports.getTopSalesStaff(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "revenue", 10);
            assertEquals(2, december.getTotalOrders()); money("6", december.getTotalRevenue());
            money("1", reports.getTopSalesStaff(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "revenue", 10).getTotalRevenue());
        } finally { TimeZone.setDefault(previous); }
    }

    @Test void todayHttpFacadeSummaryAndFilteredPagingExcludeDraftsBeforePagination() throws Exception {
        LocalDate today = dates.today();
        for (int n = 0; n < 7; n++) sale(A, "POS", n == 0 ? "120000" : "80000", today, OrderStatus.DRAFT, PaymentStatus.UNPAID);
        for (int n = 0; n < 7; n++) sale(A, "POS", "100000", today, OrderStatus.COMPLETED, PaymentStatus.PAID);
        sale(A, "POS", "450000", today, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT).setPaymentMethod("BANK_TRANSFER");
        Order deposit = sale(A, "POS", "100000", today, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PARTIALLY_PAID);
        deposit.setPaidAmount(new BigDecimal("60000")); deposit.setDebtAmount(new BigDecimal("40000"));
        sale(A, "POS", "999999", today.minusDays(1), OrderStatus.COMPLETED, PaymentStatus.PAID);
        Order deleted = sale(A, "POS", "999999", today, OrderStatus.COMPLETED, PaymentStatus.PAID);
        deleted.setIsDeleted(true);
        mvc.perform(get("/api/orders/today-sales/summary"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalOrders").value(9))
                .andExpect(jsonPath("$.pendingPaymentOrders").value(2))
                .andExpect(jsonPath("$.pendingAmount").value(490000))
                .andExpect(jsonPath("$.todayRevenue").value(700000));
        var page = facade.getTodaySales(null, null, null, 0, 2);
        assertEquals(9, page.getTotalElements()); assertEquals(2, page.getNumberOfElements());
        assertEquals(9, facade.getTodaySales(null, null, null, 4, 2).getTotalElements());
        assertEquals(1, facade.getTodaySales(null, null, null, 4, 2).getNumberOfElements());
        assertEquals(0, facade.getTodaySales(OrderStatus.DRAFT, null, null, 0, 10).getTotalElements());
        assertEquals(1, facade.getTodaySales(null, PaymentStatus.UNPAID, "BANK", 0, 1).getTotalElements());
        assertEquals(7, facade.getTodaySales(null, PaymentStatus.PAID, "CASH", 0, 1).getTotalElements());
        assertEquals(9, facade.getTodaySalesSummary().getTotalOrders());
    }

    @Test void todayFinancialTabsMatchSummaryForConfirmedPaidAndDepositOrders() {
        LocalDate today = dates.today();
        sale(A, "POS", "180000", today, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID);
        sale(A, "POS", "120000", today, OrderStatus.COMPLETED, PaymentStatus.PAID);
        sale(A, "POS", "450000", today, OrderStatus.PENDING_PAYMENT, PaymentStatus.WAITING_PAYMENT);
        sale(A, "POS", "100000", today, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PARTIALLY_PAID);
        var summary = facade.getTodaySalesSummary();

        assertAll(
                () -> assertEquals(summary.getCompletedOrders(),
                        facade.getTodaySales(OrderStatus.COMPLETED, null, null, 0, 20).getTotalElements()),
                () -> assertEquals(summary.getPendingPaymentOrders(),
                        facade.getTodaySales(OrderStatus.PENDING_PAYMENT, null, null, 0, 20).getTotalElements()));
    }

    @Test void todayFacetCountsCoverAllPagesAndRespectTheOtherFilter() throws Exception {
        LocalDate today = dates.today();
        for (int i = 0; i < 12; i++) sale(A, "POS", "100", today, OrderStatus.COMPLETED, PaymentStatus.PAID);
        for (int i = 0; i < 5; i++) sale(A, "POS", "100", today, OrderStatus.CANCELLED, PaymentStatus.UNPAID);
        for (int i = 0; i < 5; i++) sale(A, "POS", "100", today, OrderStatus.PAYMENT_CONFIRMED,
                i < 3 ? PaymentStatus.PARTIALLY_PAID : PaymentStatus.WAITING_REMAINING).setPaymentMethod("QR_CODE");
        sale(A, "POS", "100", today, OrderStatus.PAYMENT_CONFIRMED, PaymentStatus.PAID).setPaymentMethod("TRANSFER");
        for (int i = 0; i < 4; i++) sale(A, "POS", "100", today, OrderStatus.DRAFT, PaymentStatus.UNPAID);

        for (int page = 0; page < 3; page++) {
            mvc.perform(get("/api/orders/today-sales").param("page", String.valueOf(page)).param("size", "10"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(23))
                    .andExpect(jsonPath("$.statusCounts.ALL").value(23))
                    .andExpect(jsonPath("$.statusCounts.CANCELLED").value(5))
                    .andExpect(jsonPath("$.statusCounts.COMPLETED").value(13))
                    .andExpect(jsonPath("$.statusCounts.PENDING_PAYMENT").value(5))
                    .andExpect(jsonPath("$.paymentCounts.ALL").value(23))
                    .andExpect(jsonPath("$.paymentCounts.CASH").value(17))
                    .andExpect(jsonPath("$.paymentCounts.BANK_TRANSFER").value(6));
        }
        mvc.perform(get("/api/orders/today-sales").param("status", "COMPLETED")
                        .param("paymentMethod", "BANK_TRANSFER").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.statusCounts.ALL").value(6))
                .andExpect(jsonPath("$.statusCounts.PENDING_PAYMENT").value(5))
                .andExpect(jsonPath("$.statusCounts.COMPLETED").value(1))
                .andExpect(jsonPath("$.paymentCounts.ALL").value(13))
                .andExpect(jsonPath("$.paymentCounts.CASH").value(12))
                .andExpect(jsonPath("$.paymentCounts.BANK_TRANSFER").value(1));
    }

    @Test void unpaidCancellationPreservesSellerAndDoesNotReleaseTwice() throws Exception {
        UUID id = addRegular(null, null);
        authenticate(B, "SUPER_ADMIN");

        var response = facade.cancelOrder(id, new CancelOrderRequest());

        assertEquals(OrderStatus.CANCELLED, response.getStatus());
        assertEquals(A, response.getCashierId());
        assertEquals("Nhan Vien POS", response.getCashierName());
        em.flush(); em.clear();
        assertEquals(A, orders.findById(id).orElseThrow().getCashierId());
        assertThrows(InvalidOrderStatusException.class, () -> facade.cancelOrder(id, new CancelOrderRequest()));
        verify(inventoryReservations, times(1)).releaseOrderReservation(id);
    }

    private UUID addRegular(UUID orderId, UUID spoof) throws Exception {
        String body = "{\"productVariantId\":\"" + VARIANT + "\",\"quantity\":1"
                + (orderId == null ? "" : ",\"orderId\":\"" + orderId + "\"")
                + (spoof == null ? "" : ",\"cashierId\":\"" + spoof + "\",\"cashierNameSnapshot\":\"Forged\"") + "}";
        String json = mvc.perform(post("/api/orders/pos/draft/items").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(new ObjectMapper().readTree(json).get("id").asText());
    }

    private Order sale(UUID cashier, String name, String amount, LocalDate day, OrderStatus state, PaymentStatus paid) {
        BigDecimal value = new BigDecimal(amount);
        Order order = Order.builder().orderCode("REG-" + UUID.randomUUID()).orderType("POS")
                .cashierId(cashier).cashierNameSnapshot(name).status(state).paymentStatus(paid).paymentMethod("CASH")
                .originalAmount(value).discountAmount(BigDecimal.ZERO).shippingFee(BigDecimal.ZERO)
                .finalAmount(value).paidAmount(paid == PaymentStatus.PAID ? value : BigDecimal.ZERO)
                .debtAmount(paid == PaymentStatus.PAID ? BigDecimal.ZERO : value).build();
        em.persist(order);
        setCreatedAt(order, dates.startOfDay(day).plusSeconds(3600));
        return order;
    }

    // CreationTimestamp owns this immutable production column. Set fixture dates only in isolated H2.
    private void setCreatedAt(Order order, Instant time) {
        em.flush();
        em.createNativeQuery("update orders set created_at = :time where id = :id")
                .setParameter("time", time).setParameter("id", order.getId()).executeUpdate();
        em.refresh(order);
    }

    private OrderItem item(String amount) {
        BigDecimal value = new BigDecimal(amount);
        return OrderItem.builder().productVariantId(VARIANT).productNameSnapshot("Tea").quantity(BigDecimal.ONE)
                .originalUnitPrice(value).actualUnitPrice(value).discountAmount(BigDecimal.ZERO).lineTotal(value).build();
    }
    private TopSalesStaffReportResponse report(String sort, int limit) { return reports.getTopSalesStaff(DAY, DAY, sort, limit); }
    private static void money(String expected, BigDecimal actual) { assertEquals(0, new BigDecimal(expected).compareTo(actual)); }
    private void authenticate(UUID subject) { authenticate(subject, "SALE_STAFF"); }
    private void authenticate(UUID subject, String role) {
        var user = new InternalUserPrincipal(subject.toString(), "pos", "isolated-regression", Set.of(role), "regression",
                Set.of("order:create", "order:view", "report:view"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null,
                user.permissions().stream().map(SimpleGrantedAuthority::new).toList()));
    }
}
