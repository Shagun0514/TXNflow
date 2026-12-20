package com.txnflow.risk;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.restclient.RestTemplateBuilder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpRiskScoringClientTest {
    @Test
    void malformedResponseFailsClosed() throws Exception {
        withServer(0, "{not-json", client -> assertThatThrownBy(() -> client.assess(request()))
                .isInstanceOf(RiskServiceUnavailableException.class));
    }

    @Test
    void slowResponseTimesOutAndFailsClosed() throws Exception {
        withServer(250, "{}", client -> assertThatThrownBy(() -> client.assess(request()))
                .isInstanceOf(RiskServiceUnavailableException.class));
    }

    private static RiskScoreRequest request() {
        return new RiskScoreRequest("txnflow.risk.v1", 1,
                new RiskFeatureVector(6, 1, 0, 0, 0, 0, 0, 0, 0, 30,
                        0, 1, 0, 0, 1, 0));
    }

    private static void withServer(long delayMillis, String response, ClientAssertion assertion) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/risk/score", exchange -> {
            try {
                exchange.getRequestBody().readAllBytes();
                if (delayMillis > 0) Thread.sleep(delayMillis);
                byte[] payload = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
                // The client intentionally closes its connection after the tested timeout.
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var rest = new RestTemplateBuilder().connectTimeout(Duration.ofMillis(100))
                    .readTimeout(Duration.ofMillis(75)).build();
            assertion.run(new HttpRiskScoringClient(rest, url));
        } finally {
            server.stop(0);
        }
    }

    @FunctionalInterface private interface ClientAssertion {
        void run(HttpRiskScoringClient client) throws Exception;
    }
}
