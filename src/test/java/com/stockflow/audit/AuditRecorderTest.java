package com.stockflow.audit;

import java.sql.Timestamp;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AuditRecorderTest {

    @Mock
    private JdbcTemplate jdbc;
    @InjectMocks
    private AuditRecorder recorder;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingActorFailsClosed() {
        SecurityContextHolder.clearContext();

        assertRejected();
    }

    @Test
    void anonymousActorFailsClosed() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        assertRejected();
    }

    @Test
    void recordsTheAuthenticatedActor() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin", "unused", List.of()));

        recorder.record(AuditEventType.CATEGORY_CREATED, AuditResourceType.CATEGORY, "1");

        verify(jdbc).update(anyString(), eq("CATEGORY_CREATED"), eq("admin"), eq("CATEGORY"), eq("1"),
                any(Timestamp.class));
    }

    private void assertRejected() {
        assertThatThrownBy(() -> recorder.record(
                AuditEventType.CATEGORY_CREATED, AuditResourceType.CATEGORY, "1"))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(jdbc);
    }
}
