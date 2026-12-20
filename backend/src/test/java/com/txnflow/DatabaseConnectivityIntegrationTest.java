package com.txnflow;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import com.txnflow.controller.HealthController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
@AutoConfigureMockMvc
class DatabaseConnectivityIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @Test
    void connectsToTxnFlowDatabaseWithoutChangingRows() {
        assertThat(jdbc.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class))
                .isEqualTo(System.getenv().getOrDefault("MYSQL_DATABASE", "txnflow"));
        assertThat(jdbc.queryForObject("SELECT SUM(opening_balance) FROM account_opening_balances", java.math.BigDecimal.class))
                .isEqualByComparingTo("12500.0000");
    }

    @Test
    void healthEndpointReportsDatabaseConnectivity() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database").value("UP"))
                .andExpect(jsonPath("$.schema").value("UP"));
    }

    @Test
    void healthReportsDownWhenDatabaseIsReachableButRequiredTablesAreMissing() {
        JdbcTemplate incompleteDatabase = mock(JdbcTemplate.class);
        when(incompleteDatabase.queryForObject("SELECT 1", Integer.class)).thenReturn(1);
        when(incompleteDatabase.queryForObject(contains("information_schema.tables"), eq(Integer.class)))
                .thenReturn(10);

        var response = new HealthController(incompleteDatabase).health();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).containsEntry("database", "UP");
        assertThat(response.getBody()).containsEntry("schema", "DOWN");
        assertThat(response.getBody()).containsEntry("status", "DOWN");
    }
}
