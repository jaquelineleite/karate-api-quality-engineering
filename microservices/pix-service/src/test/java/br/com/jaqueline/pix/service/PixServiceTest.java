package br.com.jaqueline.pix.service;

import br.com.jaqueline.pix.domain.PixRequest;
import br.com.jaqueline.pix.domain.PixResponse;
import br.com.jaqueline.pix.persistence.PixTransactionEntity;
import br.com.jaqueline.pix.persistence.PixTransactionRepository;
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
class PixServiceTest {

    private static final String KEY = "pix-unit";
    private static final String CORRELATION = "correlation-original";
    private static final String PAYER = "conta-teste";
    private static final String RECEIVER = "destino@exemplo.com";
    private static final BigDecimal AMOUNT = new BigDecimal("150.00");
    private static final String DESCRIPTION = "transferência simulada";

    @Mock
    private PixTransactionRepository repository;

    private PixService service;

    @BeforeEach
    void setUp() {
        service = new PixService(repository);
    }

    @Test
    void deveCriarTransferenciaPendenteComDadosOriginais() {
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(PixTransactionEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PixResponse response = service.create(KEY, CORRELATION, validRequest());

        ArgumentCaptor<PixTransactionEntity> captor =
                ArgumentCaptor.forClass(PixTransactionEntity.class);
        verify(repository).saveAndFlush(captor.capture());
        PixTransactionEntity stored = captor.getValue();
        assertNotNull(UUID.fromString(response.transactionId()));
        assertEquals(stored.getTransactionId(), response.transactionId());
        assertEquals(PAYER, stored.getPayerAccount());
        assertEquals(RECEIVER, stored.getReceiverPixKey());
        assertEquals(AMOUNT, stored.getAmount());
        assertEquals(DESCRIPTION, stored.getDescription());
        assertEquals("PENDING", stored.getStatus());
        assertEquals(CORRELATION, stored.getCorrelationId());
        assertEquals(new PixResponse(stored.getTransactionId(), PAYER, RECEIVER, AMOUNT,
                "PENDING", CORRELATION), response);
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void deveRejeitarEntradaInvalidaAntesDaPersistencia(String key, PixRequest request) {
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.create(key, CORRELATION, request));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verifyNoInteractions(repository);
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                Arguments.of(null, validRequest()),
                Arguments.of("", validRequest()),
                Arguments.of("  ", validRequest()),
                Arguments.of(KEY, null),
                Arguments.of(KEY, new PixRequest(null, RECEIVER, AMOUNT, DESCRIPTION)),
                Arguments.of(KEY, new PixRequest("  ", RECEIVER, AMOUNT, DESCRIPTION)),
                Arguments.of(KEY, new PixRequest(PAYER, null, AMOUNT, DESCRIPTION)),
                Arguments.of(KEY, new PixRequest(PAYER, "", AMOUNT, DESCRIPTION)),
                Arguments.of(KEY, new PixRequest(PAYER, RECEIVER, null, DESCRIPTION)),
                Arguments.of(KEY, new PixRequest(PAYER, RECEIVER, BigDecimal.ZERO, DESCRIPTION)),
                Arguments.of(KEY, new PixRequest(PAYER, RECEIVER, new BigDecimal("-0.01"), DESCRIPTION)),
                Arguments.of(KEY, new PixRequest(PAYER, RECEIVER, new BigDecimal("1.001"), DESCRIPTION))
        );
    }

    @Test
    void deveReusarTransacaoOriginalSemNovaGravacao() {
        PixTransactionEntity stored = existingTransaction();
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.of(stored));

        PixResponse response = service.create(KEY, "correlation-retry",
                new PixRequest(PAYER, RECEIVER, new BigDecimal("150.0"), DESCRIPTION));

        assertEquals(new PixResponse(stored.getTransactionId(), PAYER, RECEIVER,
                AMOUNT, "PENDING", CORRELATION), response);
        verify(repository).findByIdempotencyKey(KEY);
        verifyNoMoreInteractions(repository);
    }

    @ParameterizedTest
    @MethodSource("conflictingRequests")
    void deveRejeitarAlteracaoEmQualquerCampoDoPayload(PixRequest changed) {
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.of(existingTransaction()));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.create(KEY, CORRELATION, changed));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(repository).findByIdempotencyKey(KEY);
        verifyNoMoreInteractions(repository);
    }

    static Stream<PixRequest> conflictingRequests() {
        return Stream.of(
                new PixRequest("outra-conta", RECEIVER, AMOUNT, DESCRIPTION),
                new PixRequest(PAYER, "outro@exemplo.com", AMOUNT, DESCRIPTION),
                new PixRequest(PAYER, RECEIVER, new BigDecimal("151.00"), DESCRIPTION),
                new PixRequest(PAYER, RECEIVER, AMOUNT, "outra descrição"),
                new PixRequest(PAYER, RECEIVER, AMOUNT, null)
        );
    }

    @Test
    void deveRecuperarTransacaoAposConflitoDeUnicidadeSimulado() {
        PixTransactionEntity stored = existingTransaction();
        when(repository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.empty(), Optional.of(stored));
        when(repository.saveAndFlush(any(PixTransactionEntity.class)))
                .thenThrow(new DataIntegrityViolationException("chave duplicada simulada"));

        PixResponse response = service.create(KEY, "correlation-retry", validRequest());

        assertEquals(stored.getTransactionId(), response.transactionId());
        assertEquals(CORRELATION, response.correlationId());
        verify(repository, times(2)).findByIdempotencyKey(KEY);
        verify(repository).saveAndFlush(any(PixTransactionEntity.class));
    }

    @Test
    void deveRejeitarPayloadDivergenteAposConflitoDeUnicidadeSimulado() {
        when(repository.findByIdempotencyKey(KEY))
                .thenReturn(Optional.empty(), Optional.of(existingTransaction()));
        when(repository.saveAndFlush(any(PixTransactionEntity.class)))
                .thenThrow(new DataIntegrityViolationException("chave duplicada simulada"));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.create(KEY, CORRELATION,
                        new PixRequest(PAYER, RECEIVER, new BigDecimal("151.00"), DESCRIPTION)));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(repository, times(2)).findByIdempotencyKey(KEY);
        verify(repository).saveAndFlush(any(PixTransactionEntity.class));
    }

    @Test
    void naoDeveMascararFalhaDeIntegridadeSemRegistroCorrespondente() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException(
                "falha de integridade sem registro correspondente");
        when(repository.findByIdempotencyKey(KEY)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(PixTransactionEntity.class))).thenThrow(failure);

        assertSame(failure, assertThrows(DataIntegrityViolationException.class,
                () -> service.create(KEY, CORRELATION, validRequest())));

        verify(repository, times(2)).findByIdempotencyKey(KEY);
        verify(repository).saveAndFlush(any(PixTransactionEntity.class));
    }

    @Test
    void deveConsultarTransacaoExistente() {
        PixTransactionEntity stored = existingTransaction();
        when(repository.findById(stored.getTransactionId())).thenReturn(Optional.of(stored));

        PixResponse response = service.findById(stored.getTransactionId());

        assertEquals(new PixResponse(stored.getTransactionId(), PAYER, RECEIVER,
                AMOUNT, "PENDING", CORRELATION), response);
        verify(repository).findById(stored.getTransactionId());
        verifyNoMoreInteractions(repository);
    }

    @Test
    void deveRetornarNotFoundParaTransacaoInexistente() {
        when(repository.findById("inexistente")).thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.findById("inexistente"));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verify(repository).findById("inexistente");
        verifyNoMoreInteractions(repository);
    }

    private static PixRequest validRequest() {
        return new PixRequest(PAYER, RECEIVER, AMOUNT, DESCRIPTION);
    }

    private PixTransactionEntity existingTransaction() {
        return new PixTransactionEntity("pix-original", KEY, PAYER, RECEIVER, AMOUNT,
                DESCRIPTION, "PENDING", CORRELATION);
    }
}
