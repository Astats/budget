package com.astats.budget.transaction.internal;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.UnprocessableEntityException;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** The statements are tested by ImportIT and ImportServiceIT. */
class BulkTransactionsTest {

    private static final UUID USER = UUID.randomUUID();

    private final TransactionRepository repository = mock(TransactionRepository.class);
    private final CurrentUser currentUser = mock(CurrentUser.class);
    private final BulkTransactions transactions = new BulkTransactions(
            repository, mock(JdbcClient.class), new JsonMapper(), currentUser, UUID::randomUUID, Clock.systemUTC());

    @Test
    @DisplayName("more than a million transactions are refused")
    void limit() {
        when(currentUser.requireId()).thenReturn(USER);
        assertThatCode(transactions::requireWithinLimit).doesNotThrowAnyException();

        when(repository.hasMoreThan(1_000_000, USER)).thenReturn(true);
        assertThatThrownBy(transactions::requireWithinLimit)
                .isInstanceOf(UnprocessableEntityException.class)
                .extracting("code")
                .isEqualTo("too-many-transactions");
    }
}
