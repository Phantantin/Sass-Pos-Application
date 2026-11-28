package com.tindev.service.impl;

import com.tindev.domain.SubscriptionPlan;
import com.tindev.domain.SubscriptionStatus;
import com.tindev.domain.UserRole;
import com.tindev.configuration.StripeProperties;
import com.tindev.exceptions.ApiException;
import com.tindev.exceptions.UserException;
import com.tindev.modal.Store;
import com.tindev.modal.StoreSubscription;
import com.tindev.modal.User;
import com.tindev.payload.dto.SubscriptionDTO;
import com.tindev.payload.dto.SubscriptionUpdateRequest;
import com.tindev.repository.StoreRepository;
import com.tindev.repository.StoreSubscriptionRepository;
import com.tindev.service.UserService;
import com.tindev.service.AuditLogService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SubscriptionServiceImplTest {

    @Mock
    private StoreSubscriptionRepository subscriptionRepository;
    @Mock
    private StoreRepository storeRepository;
    @Mock
    private UserService userService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private StripeProperties stripeProperties;
    @InjectMocks
    private SubscriptionServiceImpl subscriptionService;

    @Test
    void newStoreReceivesFreeTrialSubscription() {
        Store store = store(10L);
        when(subscriptionRepository.existsByStoreId(store.getId())).thenReturn(false);
        when(subscriptionRepository.save(any(StoreSubscription.class))).thenAnswer(invocation -> invocation.getArgument(0));

        subscriptionService.initializeTrial(store);

        ArgumentCaptor<StoreSubscription> captor = ArgumentCaptor.forClass(StoreSubscription.class);
        verify(subscriptionRepository).save(captor.capture());
        StoreSubscription saved = captor.getValue();
        assertEquals(SubscriptionPlan.FREE, saved.getPlan());
        assertEquals(SubscriptionStatus.TRIALING, saved.getStatus());
        assertNotNull(saved.getTrialStart());
        assertEquals(saved.getTrialStart().plusDays(14), saved.getTrialEnd());
    }

    @Test
    void freePlanDoesNotLimitBranchesEmployeesOrProducts() {
        Store store = store(10L);
        StoreSubscription subscription = StoreSubscription.builder()
                .store(store)
                .plan(SubscriptionPlan.FREE)
                .status(SubscriptionStatus.ACTIVE)
                .currentPeriodEnd(LocalDateTime.now().plusDays(1))
                .build();
        when(subscriptionRepository.findByStoreId(store.getId())).thenReturn(Optional.of(subscription));
        subscriptionService.assertCanCreateBranch(store);
        subscriptionService.assertCanCreateEmployee(store);
        subscriptionService.assertCanCreateProduct(store);

        assertEquals(-1, SubscriptionPlan.FREE.branchLimit());
        assertEquals(-1, SubscriptionPlan.FREE.employeeLimit());
        assertEquals(-1, SubscriptionPlan.FREE.productLimit());
    }

    @Test
    void disabledStripeRejectsWebhookWithoutTryingToProcessItsPayload() {
        when(stripeProperties.enabled()).thenReturn(false);

        ApiException exception = assertThrows(ApiException.class,
                () -> subscriptionService.handleStripeWebhook("{}", "untrusted-signature"));

        assertEquals(503, exception.status().value());
    }

    @Test
    void adminUpdatingExpiredSubscriptionToActiveExtendsPeriodWhenEndDateOmitted() throws UserException {
        User admin = adminUser();
        Store store = store(10L);
        LocalDateTime past = LocalDateTime.now().minusDays(30);
        StoreSubscription subscription = StoreSubscription.builder()
                .id(1L)
                .store(store)
                .plan(SubscriptionPlan.FREE)
                .status(SubscriptionStatus.EXPIRED)
                .trialEnd(past)
                .currentPeriodEnd(past)
                .build();
        when(userService.getCurrentUser()).thenReturn(admin);
        when(storeRepository.findById(store.getId())).thenReturn(Optional.of(store));
        when(subscriptionRepository.findByStoreId(store.getId())).thenReturn(Optional.of(subscription));
        when(subscriptionRepository.save(any(StoreSubscription.class))).thenAnswer(inv -> inv.getArgument(0));

        SubscriptionUpdateRequest request = new SubscriptionUpdateRequest();
        request.setPlan(SubscriptionPlan.BASIC);
        request.setStatus(SubscriptionStatus.ACTIVE);

        SubscriptionDTO result = subscriptionService.updateSubscription(store.getId(), request);

        assertEquals(SubscriptionPlan.BASIC, result.getPlan());
        assertEquals(SubscriptionStatus.ACTIVE, result.getStatus());
        assertTrue(result.getCurrentPeriodEnd().isAfter(LocalDateTime.now().plusMonths(11)));
    }

    @Test
    void adminUpdatingToTrialingWithCustomPeriodEndAlignsTrialEnd() throws UserException {
        User admin = adminUser();
        Store store = store(10L);
        LocalDateTime past = LocalDateTime.now().minusDays(30);
        LocalDateTime nextMonth = LocalDateTime.now().plusDays(30);
        StoreSubscription subscription = StoreSubscription.builder()
                .id(1L)
                .store(store)
                .plan(SubscriptionPlan.FREE)
                .status(SubscriptionStatus.EXPIRED)
                .trialEnd(past)
                .currentPeriodEnd(past)
                .build();
        when(userService.getCurrentUser()).thenReturn(admin);
        when(storeRepository.findById(store.getId())).thenReturn(Optional.of(store));
        when(subscriptionRepository.findByStoreId(store.getId())).thenReturn(Optional.of(subscription));
        when(subscriptionRepository.save(any(StoreSubscription.class))).thenAnswer(inv -> inv.getArgument(0));

        SubscriptionUpdateRequest request = new SubscriptionUpdateRequest();
        request.setPlan(SubscriptionPlan.FREE);
        request.setStatus(SubscriptionStatus.TRIALING);
        request.setCurrentPeriodEnd(nextMonth);

        SubscriptionDTO result = subscriptionService.updateSubscription(store.getId(), request);

        assertEquals(nextMonth, result.getCurrentPeriodEnd());
        assertEquals(nextMonth, result.getTrialEnd());
    }

    @Test
    void systemAdminBypassesExpiredSubscriptionGuardWhileTenantUserIsBlocked() throws UserException {
        Store store = store(10L);
        LocalDateTime past = LocalDateTime.now().minusDays(10);
        StoreSubscription expired = StoreSubscription.builder()
                .store(store)
                .plan(SubscriptionPlan.FREE)
                .status(SubscriptionStatus.ACTIVE)
                .currentPeriodEnd(past)
                .build();

        when(userService.getCurrentUser()).thenReturn(adminUser());
        subscriptionService.assertCanCreateBranch(store);
        subscriptionService.assertCanCreateEmployee(store);
        subscriptionService.assertCanCreateProduct(store);
        verify(subscriptionRepository, never()).findByStoreId(any());

        User storeAdmin = new User();
        storeAdmin.setId(2L);
        storeAdmin.setRole(UserRole.ROLE_STORE_ADMIN);
        when(userService.getCurrentUser()).thenReturn(storeAdmin);
        when(subscriptionRepository.findByStoreId(store.getId())).thenReturn(Optional.of(expired));

        ApiException exception = assertThrows(ApiException.class, () -> subscriptionService.assertCanCreateBranch(store));
        assertEquals(403, exception.status().value());
        assertEquals(SubscriptionStatus.EXPIRED, expired.getStatus());
    }

    private User adminUser() {
        User admin = new User();
        admin.setId(1L);
        admin.setRole(UserRole.ROLE_ADMIN);
        return admin;
    }

    private Store store(Long id) {
        Store store = new Store();
        store.setId(id);
        return store;
    }
}
