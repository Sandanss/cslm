package com.cslm.service;

import com.cslm.domain.AssetCategory;
import com.cslm.domain.NotificationHistory;
import com.cslm.domain.NotificationRule;
import com.cslm.domain.SemaphoreStatus;
import com.cslm.domain.Team;
import com.cslm.domain.User;
import com.cslm.repository.NotificationHistoryRepository;
import com.cslm.repository.UserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationServiceTest {

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final NotificationHistoryRepository notificationHistoryRepository = mock(NotificationHistoryRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final SemaphoreService semaphoreService = mock(SemaphoreService.class);
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

    private final NotificationService notificationService =
            new NotificationService(mailSender, notificationHistoryRepository, userRepository, semaphoreService, meterRegistry);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(notificationService, "fromAddress", "cslm@example.com");
        when(notificationHistoryRepository.save(any(NotificationHistory.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void sendsOneEmailPerActiveTeamMemberAndRecordsSent() {
        Team team = Team.builder().id(1L).name("Platform Security").build();
        User alice = User.builder().email("alice@bank.com").active(true).build();
        User bob = User.builder().email("bob@bank.com").active(true).build();
        when(userRepository.findByTeam_IdAndActiveTrue(1L)).thenReturn(List.of(alice, bob));

        LocalDate expiration = LocalDate.now().plusDays(5);
        when(semaphoreService.daysRemaining(expiration)).thenReturn(5L);
        when(semaphoreService.statusFor(expiration)).thenReturn(SemaphoreStatus.RED);

        List<NotificationHistory> histories = notificationService.sendExpirationNotification(
                AssetCategory.CERTIFICATE, 100L, "api-prod", "Corporate Banking", "PRODUCTION",
                team, expiration, "OpenShift", NotificationRule.builder().id(7L).daysBefore(7).build());

        assertThat(histories).hasSize(2);
        assertThat(histories).allMatch(h -> "SENT".equals(h.getStatus()));
        assertThat(histories).extracting(NotificationHistory::getRecipient)
                .containsExactlyInAnyOrder("alice@bank.com", "bob@bank.com");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(2)).send(captor.capture());
        assertThat(captor.getAllValues()).allMatch(m -> m.getSubject().contains("api-prod"));
        assertThat(captor.getAllValues()).allMatch(m -> "cslm@example.com".equals(m.getFrom()));

        assertThat(meterRegistry.counter("cslm.notifications.sent", "assetType", "CERTIFICATE", "status", "SENT")
                .count()).isEqualTo(2.0);
    }

    @Test
    void recordsFailedWhenMailSenderThrows() {
        Team team = Team.builder().id(1L).name("Platform Security").build();
        User alice = User.builder().email("alice@bank.com").active(true).build();
        when(userRepository.findByTeam_IdAndActiveTrue(1L)).thenReturn(List.of(alice));
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(SimpleMailMessage.class));

        LocalDate expiration = LocalDate.now().plusDays(5);
        when(semaphoreService.daysRemaining(expiration)).thenReturn(5L);
        when(semaphoreService.statusFor(expiration)).thenReturn(SemaphoreStatus.RED);

        List<NotificationHistory> histories = notificationService.sendExpirationNotification(
                AssetCategory.CERTIFICATE, 100L, "api-prod", "Corporate Banking", "PRODUCTION",
                team, expiration, "OpenShift", NotificationRule.builder().id(7L).daysBefore(7).build());

        assertThat(histories).hasSize(1);
        assertThat(histories.get(0).getStatus()).isEqualTo("FAILED");
        assertThat(histories.get(0).getErrorMessage()).contains("SMTP down");

        assertThat(meterRegistry.counter("cslm.notifications.sent", "assetType", "CERTIFICATE", "status", "FAILED")
                .count()).isEqualTo(1.0);
    }

    @Test
    void recordsFailedPlaceholderWhenTeamHasNoActiveMembers() {
        Team team = Team.builder().id(2L).name("Empty Team").build();
        when(userRepository.findByTeam_IdAndActiveTrue(2L)).thenReturn(List.of());

        LocalDate expiration = LocalDate.now().plusDays(5);
        when(semaphoreService.daysRemaining(expiration)).thenReturn(5L);
        when(semaphoreService.statusFor(expiration)).thenReturn(SemaphoreStatus.RED);

        List<NotificationHistory> histories = notificationService.sendExpirationNotification(
                AssetCategory.CERTIFICATE, 100L, "api-prod", "Corporate Banking", "PRODUCTION",
                team, expiration, "OpenShift", NotificationRule.builder().id(7L).daysBefore(7).build());

        assertThat(histories).hasSize(1);
        assertThat(histories.get(0).getStatus()).isEqualTo("FAILED");
        assertThat(histories.get(0).getRecipient()).isEqualTo("(no recipient configured)");
        verifyNoInteractions(mailSender);
    }

    @Test
    void recordsFailedPlaceholderWhenTeamIsNull() {
        LocalDate expiration = LocalDate.now().minusDays(1);
        when(semaphoreService.daysRemaining(expiration)).thenReturn(-1L);
        when(semaphoreService.statusFor(expiration)).thenReturn(SemaphoreStatus.EXPIRED);

        List<NotificationHistory> histories = notificationService.sendExpirationNotification(
                AssetCategory.SECRET, 200L, "db-password", "Payments", "PRODUCTION",
                null, expiration, null, NotificationRule.builder().id(1L).daysBefore(0).build());

        assertThat(histories).hasSize(1);
        assertThat(histories.get(0).getStatus()).isEqualTo("FAILED");
        verifyNoInteractions(userRepository);
    }

    @Test
    void alreadyNotifiedTodayDelegatesToRepository() {
        when(notificationHistoryRepository.existsByAssetTypeAndAssetIdAndRuleIdAndSentAtBetween(
                eq(AssetCategory.CERTIFICATE), eq(100L), eq(7L), any(), any()))
                .thenReturn(true);

        boolean result = notificationService.alreadyNotifiedToday(AssetCategory.CERTIFICATE, 100L, 7L);

        assertThat(result).isTrue();
    }
}
