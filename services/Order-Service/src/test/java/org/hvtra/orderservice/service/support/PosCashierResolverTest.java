package org.hvtra.orderservice.service.support;

import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.orderservice.client.IdentityUserClient;
import org.hvtra.orderservice.controller.OrderController;
import org.hvtra.orderservice.controller.PosCashierRequestAdvice;
import org.hvtra.orderservice.dto.request.CreateOrderRequest;
import org.hvtra.orderservice.dto.response.OrderResponse;
import org.hvtra.orderservice.service.PosOfflineCheckoutService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PosCashierResolverTest {
    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private final IdentityUserClient directory = mock(IdentityUserClient.class);
    private final PosCashierResolver resolver = new PosCashierResolver(directory);
    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    @Test void onlyMatchingVerifiedSubjectSuppliesFullName() {
        authenticate(ID.toString(), "pos", "SALE_STAFF");
        when(directory.findBySubjects(List.of(ID.toString()))).thenReturn(List.of(
                new IdentityUserClient.UserBrief(UUID.randomUUID().toString(), "Other employee", "other", null),
                new IdentityUserClient.UserBrief(ID.toString(), " Nhan Vien POS ", "pos", null)));
        assertEquals(new PosCashierResolver.Cashier(ID, "Nhan Vien POS"), resolver.currentCashier());
        verify(directory, times(1)).findBySubjects(List.of(ID.toString()));
    }

    @Test void unavailableDirectoryFallsBackToVerifiedUsername() {
        authenticate(ID.toString(), "verified-user", "SALE_STAFF");
        when(directory.findBySubjects(anyList())).thenThrow(new IllegalStateException("unavailable"));
        assertEquals(new PosCashierResolver.Cashier(ID, "verified-user"), resolver.currentCashier());
    }

    @Test void missingDisplayNameCannotBorrowAnotherEmployeesName() {
        authenticate(ID.toString(), "verified-user", "SALE_STAFF");
        when(directory.findBySubjects(anyList())).thenReturn(List.of(
                new IdentityUserClient.UserBrief(UUID.randomUUID().toString(), "Wrong seller", "wrong", null),
                new IdentityUserClient.UserBrief(ID.toString(), "  ", "unverified-alias", null)));
        assertEquals("verified-user", resolver.currentCashier().name());
    }

    @ParameterizedTest @ValueSource(strings = {"SYSTEM", "APPLICATION"})
    void serviceActorsCannotBecomeSellers(String role) {
        authenticate(ID.toString(), "service", role);
        assertThrows(AccessDeniedException.class, resolver::currentCashier);
        verifyNoInteractions(directory);
    }

    @Test void nonUuidSubjectIsNotSilentlyReplacedWithClientOrDefaultEmployee() {
        authenticate("service:payment", "service", "SALE_STAFF");
        assertThrows(AccessDeniedException.class, resolver::currentCashier);
        verifyNoInteractions(directory);
    }

    @Test void unauthenticatedRequestCannotResolveSeller() {
        SecurityContextHolder.clearContext();
        assertThrows(RuntimeException.class, resolver::currentCashier);
        verifyNoInteractions(directory);
    }

    @Test void offlineHttpContractReplacesBothClientSuppliedCashierFields() throws Exception {
        authenticate(ID.toString(), "pos", "SALE_STAFF");
        when(directory.findBySubjects(anyList())).thenReturn(List.of(
                new IdentityUserClient.UserBrief(ID.toString(), "Nhan Vien POS", "pos", null)));
        var offline = mock(PosOfflineCheckoutService.class);
        when(offline.checkout(any())).thenAnswer(call -> {
            CreateOrderRequest request = call.getArgument(0);
            assertEquals(ID, request.getCashierId());
            assertEquals("Nhan Vien POS", request.getCashierNameSnapshot());
            return OrderResponse.builder().cashierId(request.getCashierId())
                    .cashierName(request.getCashierNameSnapshot()).build();
        });
        var mvc = MockMvcBuilders.standaloneSetup(new OrderController(null, offline, null, null, null))
                .setControllerAdvice(new PosCashierRequestAdvice(resolver)).build();
        mvc.perform(post("/api/orders/pos/offline-checkout").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cashierId\":\"" + UUID.randomUUID() + "\",\"cashierNameSnapshot\":\"Forged\","
                                + "\"items\":[{\"productVariantId\":\"" + ID + "\",\"quantity\":1}]}"))
                .andExpect(status().isOk());
        verify(offline).checkout(any());
    }

    private void authenticate(String subject, String username, String role) {
        var principal = new InternalUserPrincipal(subject, username, "isolated-test", Set.of(role), "test", Set.of("order:create"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null,
                List.of(new SimpleGrantedAuthority("order:create"))));
    }
}
