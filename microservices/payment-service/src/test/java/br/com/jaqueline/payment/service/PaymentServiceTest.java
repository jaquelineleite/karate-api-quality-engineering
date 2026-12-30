package br.com.jaqueline.payment.service;

import br.com.jaqueline.payment.domain.PaymentRequest;
import br.com.jaqueline.payment.domain.PaymentResponse;
import br.com.jaqueline.payment.persistence.PaymentEntity;
import br.com.jaqueline.payment.persistence.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final String KEY = "payment-unit";
    private static final String CORRELATION = "correlation-original";
    private static final Long BOOKING_ID = 42L;
    private static final BigDecimal AMOUNT = new BigDecimal("850.00");

    @Mock
    private PaymentRepository repository;

    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(repository);
    }

    @Test
    void deveCriarPagamentoComDadosEEstadoAprovado() {
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(PaymentEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PaymentResponse response = service.process(KEY, CORRELATION, validRequest());

        ArgumentCaptor<PaymentEntity> captor = ArgumentCaptor.forClass(PaymentEntity.class);
        verify(repository).saveAndFlush(captor.capture());
        PaymentEntity stored = captor.getValue();
        assertNotNull(UUID.fromString(response.paymentId()));
        assertEquals(stored.getPaymentId(), response.paymentId());
        assertEquals(BOOKING_ID, stored.getBookingId());
        assertEquals(AMOUNT, stored.getAmount());
        assertEquals("APPROVED", stored.getStatus());
        assertEquals(CORRELATION, stored.getCorrelationId());
        assertEquals(new PaymentResponse(stored.getPaymentId(), BOOKING_ID,
                "APPROVED", CORRELATION), response);
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void deveRejeitarEntradaInvalidaSemConsultarOuGravar(
            String key, PaymentRequest request) {
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.process(key, CORRELATION, request));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verifyNoInteractions(repository);
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(null, validRequest()),
                Arguments.of("", validRequest()),
                Arguments.of("  ", validRequest()),
                Arguments.of(KEY, null),
                Arguments.of(KEY, new PaymentRequest(null, AMOUNT)),
                Arguments.of(KEY, new PaymentRequest(BOOKING_ID, null)),
                Arguments.of(KEY, new PaymentRequest(BOOKING_ID, BigDecimal.ZERO)),
                Arguments.of(KEY, new PaymentRequest(BOOKING_ID, new BigDecimal("-1.00")))
        );
    }

    @Test
    void deveRetornarPagamentoOriginalSemNovaGravacao() {
        PaymentEntity stored = existingPayment();
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.of(stored));

        PaymentResponse response = service.process(KEY, "correlation-retry",
                new PaymentRequest(BOOKING_ID, new BigDecimal("850.0")));

        assertEquals(new PaymentResponse(stored.getPaymentId(), BOOKING_ID,
                "APPROVED", CORRELATION), response);
        verify(repository).findByIdempotencyKey(KEY);
        verifyNoMoreInteractions(repository);
    }

    @ParameterizedTest
    @MethodSource("conflictingRequests")
    void deveRejeitarMudancaDePayloadSemNovaGravacao(PaymentRequest changed) {
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.of(existingPayment()));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.process(KEY, CORRELATION, changed));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(repository).findByIdempotencyKey(KEY);
        verifyNoMoreInteractions(repository);
    }

    static Stream<PaymentRequest> conflictingRequests() {
        return Stream.of(
                new PaymentRequest(43L, AMOUNT),
                new PaymentRequest(BOOKING_ID, new BigDecimal("851.00"))
        );
    }

    @Test
    void deveRecuperarPagamentoExistenteAposConflitoDeUnicidadeSimulado() {
        PaymentEntity stored = existingPayment();
        when(repository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.empty(), Optional.of(stored));
        when(repository.saveAndFlush(any(PaymentEntity.class)))
                .thenThrow(new DataIntegrityViolationException("chave duplicada simulada"));

        PaymentResponse response = service.process(KEY, "correlation-retry", validRequest());

        assertEquals(stored.getPaymentId(), response.paymentId());
        assertEquals(CORRELATION, response.correlationId());
        verify(repository, times(2)).findByIdempotencyKey(KEY);
        verify(repository).saveAndFlush(any(PaymentEntity.class));
    }

    @Test
    void deveRejeitarPayloadDivergenteAposConflitoDeUnicidadeSimulado() {
        when(repository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.empty(), Optional.of(existingPayment()));
        when(repository.saveAndFlush(any(PaymentEntity.class)))
                .thenThrow(new DataIntegrityViolationException("chave duplicada simulada"));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.process(KEY, CORRELATION,
                        new PaymentRequest(BOOKING_ID, new BigDecimal("900.00"))));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(repository, times(2)).findByIdempotencyKey(KEY);
        verify(repository).saveAndFlush(any(PaymentEntity.class));
    }

    @Test
    void naoDeveMascararFalhaDeIntegridadeSemRegistroCorrespondente() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException(
                "falha de integridade sem registro correspondente");
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(PaymentEntity.class))).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> service.process(KEY, CORRELATION, validRequest())));

        verify(repository, times(2)).findByIdempotencyKey(KEY);
        verify(repository).saveAndFlush(any(PaymentEntity.class));
    }

    private static PaymentRequest validRequest() {
        return new PaymentRequest(BOOKING_ID, AMOUNT);
    }

    private PaymentEntity existingPayment() {
        return new PaymentEntity("payment-original", KEY, BOOKING_ID, AMOUNT,
                "APPROVED", CORRELATION);
    }
}
