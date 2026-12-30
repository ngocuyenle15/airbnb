package com.bookingservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Answers;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class BookingOverlapConstraintCheckTest {

    @ParameterizedTest
    @CsvSource({"PostgreSQL,false,true", "PostgreSQL,true,false", "H2,false,false"})
    void logsAnErrorOnlyWhenPostgresLacksTheConstraint(
            String product, boolean exists, boolean expectError, CapturedOutput output) throws Exception {
        Connection connection = mock(Connection.class, Answers.RETURNS_DEEP_STUBS);
        when(connection.getMetaData().getDatabaseProductName()).thenReturn(product);
        Statement statement = mock(Statement.class);
        ResultSet result = mock(ResultSet.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(any())).thenReturn(result);
        when(result.next()).thenReturn(true);
        when(result.getBoolean(1)).thenReturn(exists);
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);

        new BookingOverlapConstraintCheck(dataSource).check();

        assertThat(output.getAll().contains("bookings_no_date_overlap is MISSING")).isEqualTo(expectError);
    }

    @Test
    void databaseFailureIsNotPropagated() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("down"));
        assertThatCode(() -> new BookingOverlapConstraintCheck(dataSource).check()).doesNotThrowAnyException();
    }
}
