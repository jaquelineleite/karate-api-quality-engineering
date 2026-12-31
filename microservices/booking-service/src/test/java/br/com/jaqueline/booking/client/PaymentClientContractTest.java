package br.com.jaqueline.booking.client;

import br.com.jaqueline.booking.service.port.PaymentGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contrato do consumidor Booking: exercita o adaptador HTTP real contra
 * um dublê local em porta dinâmica. O Karate verifica o provedor real.
 */
class PaymentClientContractTest {

    private static final String PAYMENT_ID = "ada68da6-1111-4444-8888-5eea54675f8c";
    private static final Long BOOKING_ID = 42L;
    private static final BigDecimal AMOUNT = new BigDecimal("150.25");
    private static final String CORRELATION = "contract-local-42";

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<RecordedRequest> captured = new AtomicReference<>();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void enviaContratoEsperadoEDesserializaResposta() throws IOException {
        PaymentClient client = stub(200, approvedResponse(""));
        PaymentGateway.PaymentResponse response = call(client);
        assertRequest();
        assertResponse(response);
    }

    @Test
    void permaneceCompativelComCampoAdicionalNaResposta() throws IOException {
        PaymentClient client = stub(200, approvedResponse(
                ", \"providerMetadata\": {\"version\": 2}"));
        assertResponse(call(client));
        assertRequest();
    }

    @Test
    void propagaConflitoHttpSemInterpretarComoPagamentoAprovado() throws IOException {
        PaymentClient client = stub(409, """
                {"status":409,"error":"Conflict","path":"/payments"}
                """);

        HttpClientErrorException exception = assertThrows(
                HttpClientErrorException.class, () -> call(client));
        assertEquals(409, exception.getStatusCode().value());
        assertRequest();
    }

    @Test
    void rejeitaRespostaComTipoIncompativelNoIdentificador() throws IOException {
        PaymentClient client = stub(200, """
                {"paymentId":"ada68da6-1111-4444-8888-5eea54675f8c",
                 "bookingId":{"value":42},"status":"APPROVED",
                 "correlationId":"contract-local-42"}
                """);

        assertThrows(RestClientException.class, () -> call(client));
        assertRequest();
    }

    private PaymentGateway.PaymentResponse call(PaymentClient client) {
        return client.processPayment(BOOKING_ID, AMOUNT, CORRELATION, null);
    }

    private void assertResponse(PaymentGateway.PaymentResponse response) {
        assertNotNull(response);
        assertEquals(PAYMENT_ID, response.paymentId());
        assertEquals(BOOKING_ID, response.bookingId());
        assertEquals("APPROVED", response.status());
        assertEquals(CORRELATION, response.correlationId());
    }

    private String approvedResponse(String additionalFields) {
        return """
                {"paymentId":"%s","bookingId":42,"status":"APPROVED",
                 "correlationId":"%s"%s}
                """.formatted(PAYMENT_ID, CORRELATION, additionalFields);
    }

    private PaymentClient stub(int status, String response) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                byte[] body = exchange.getRequestBody().readAllBytes();
                captured.set(new RecordedRequest(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        exchange.getRequestHeaders().getFirst("X-Correlation-ID"),
                        exchange.getRequestHeaders().getFirst("X-Idempotency-Key"),
                        exchange.getRequestHeaders().getFirst("X-Test-Delay-Ms"),
                        new String(body, StandardCharsets.UTF_8)));

                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.start();

        return new PaymentClient(RestClient.builder(),
                "http://127.0.0.1:" + server.getAddress().getPort(), false);
    }

    private void assertRequest() throws IOException {
        RecordedRequest request = captured.get();
        assertNotNull(request);
        assertEquals("POST", request.method());
        assertEquals("/payments", request.path());
        assertNotNull(request.contentType());
        assertTrue(request.contentType().startsWith("application/json"));
        assertEquals(CORRELATION, request.correlationId());
        assertEquals("booking-42", request.idempotencyKey());
        assertNull(request.testDelay());

        JsonNode payload = mapper.readTree(request.body());
        assertTrue(payload.isObject());
        assertEquals(2, payload.size());
        assertTrue(payload.path("bookingId").isIntegralNumber());
        assertEquals(42, payload.path("bookingId").longValue());
        assertTrue(payload.path("amount").isNumber());
        assertEquals(0, AMOUNT.compareTo(payload.path("amount").decimalValue()));
    }

    private record RecordedRequest(String method, String path, String contentType,
                                   String correlationId, String idempotencyKey,
                                   String testDelay, String body) {
    }
}
