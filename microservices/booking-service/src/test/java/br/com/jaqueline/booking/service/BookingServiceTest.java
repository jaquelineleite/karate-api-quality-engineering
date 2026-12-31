package br.com.jaqueline.booking.service;

import br.com.jaqueline.booking.domain.Booking;
import br.com.jaqueline.booking.repository.BookingRepository;
import br.com.jaqueline.booking.service.port.PaymentGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    private static final long ID = 42L;
    private static final BigDecimal AMOUNT = new BigDecimal("150.00");
    private static final String CORRELATION = "booking-unit";

    @Mock
    private BookingRepository repository;

    @Mock
    private PaymentGateway paymentGateway;

    private BookingService service;

    @BeforeEach
    void setUp() {
        service = new BookingService(repository, paymentGateway);
    }

    @ParameterizedTest
    @CsvSource({"APPROVED, CONFIRMED", "DECLINED, PAYMENT_FAILED"})
    void devePersistirReservaAntesDoPagamentoEAtualizarEstado(
            String paymentStatus, String expectedStatus) {
        Booking booking = newBooking();
        List<String> states = simulatePersistence();
        when(paymentGateway.processPayment(ID, AMOUNT, CORRELATION, 125L))
                .thenReturn(payment(paymentStatus));

        Booking result = service.create(booking, 125L);

        assertSame(booking, result);
        assertEquals(ID, result.getId());
        assertEquals(expectedStatus, result.getStatus());
        assertEquals(List.of("PENDING", expectedStatus), states);
        InOrder ordered = inOrder(repository, paymentGateway);
        ordered.verify(repository).save(booking);
        ordered.verify(paymentGateway).processPayment(ID, AMOUNT, CORRELATION, 125L);
        ordered.verify(repository).save(booking);
        ordered.verifyNoMoreInteractions();
    }

    @Test
    void devePreservarResultadoDesconhecidoQuandoPagamentoExpira() {
        Booking booking = newBooking();
        List<String> states = simulatePersistence();
        when(paymentGateway.processPayment(ID, AMOUNT, CORRELATION, null))
                .thenThrow(new ResourceAccessException("timeout simulado"));

        Booking result = service.create(booking, null);

        assertEquals("PAYMENT_UNKNOWN", result.getStatus());
        assertEquals(List.of("PENDING", "PAYMENT_UNKNOWN"), states);
        verify(paymentGateway).processPayment(ID, AMOUNT, CORRELATION, null);
        verify(repository, times(2)).save(booking);
    }

    @Test
    void naoDeveSolicitarPagamentoSePersistenciaInicialFalhar() {
        Booking booking = newBooking();
        IllegalStateException failure = new IllegalStateException("persistência indisponível");
        when(repository.save(booking)).thenThrow(failure);

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> service.create(booking, null)));

        verifyNoInteractions(paymentGateway);
        verify(repository).save(booking);
    }

    @Test
    void deveRetornarVazioParaRetentativaDeReservaInexistente() {
        when(repository.findById(ID)).thenReturn(Optional.empty());

        assertTrue(service.retryPayment(ID).isEmpty());

        verify(repository).findById(ID);
        verifyNoMoreInteractions(repository);
        verifyNoInteractions(paymentGateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONFIRMED", "PAYMENT_FAILED", "PENDING"})
    void deveBloquearRetentativaDeReservaSemEstadoDesconhecido(String status) {
        Booking booking = persistedBooking(status);
        when(repository.findById(ID)).thenReturn(Optional.of(booking));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.retryPayment(ID));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(status, booking.getStatus());
        verify(repository).findById(ID);
        verifyNoMoreInteractions(repository);
        verifyNoInteractions(paymentGateway);
    }

    @ParameterizedTest
    @CsvSource({"APPROVED, CONFIRMED", "DECLINED, PAYMENT_FAILED"})
    void deveRecuperarPagamentoDesconhecidoComMesmosDados(
            String paymentStatus, String expectedStatus) {
        Booking booking = persistedBooking("PAYMENT_UNKNOWN");
        when(repository.findById(ID)).thenReturn(Optional.of(booking));
        when(repository.save(booking)).thenReturn(booking);
        when(paymentGateway.processPayment(ID, AMOUNT, CORRELATION, null))
                .thenReturn(payment(paymentStatus));

        Booking result = service.retryPayment(ID).orElseThrow();

        assertSame(booking, result);
        assertEquals(expectedStatus, result.getStatus());
        verify(paymentGateway).processPayment(ID, AMOUNT, CORRELATION, null);
        verify(repository).save(booking);
    }

    @Test
    void deveManterEstadoDesconhecidoQuandoRetentativaTambemFalhar() {
        Booking booking = persistedBooking("PAYMENT_UNKNOWN");
        when(repository.findById(ID)).thenReturn(Optional.of(booking));
        when(repository.save(booking)).thenReturn(booking);
        when(paymentGateway.processPayment(ID, AMOUNT, CORRELATION, null))
                .thenThrow(new ResourceAccessException("novo timeout simulado"));

        Booking result = service.retryPayment(ID).orElseThrow();

        assertEquals("PAYMENT_UNKNOWN", result.getStatus());
        verify(repository).save(booking);
    }

    private Booking newBooking() {
        Booking booking = new Booking();
        booking.setCustomerName("Cliente de teste");
        booking.setTotalPrice(AMOUNT);
        booking.setCorrelationId(CORRELATION);
        return booking;
    }

    private Booking persistedBooking(String status) {
        Booking booking = newBooking();
        // Simula o identificador atribuído pelo JPA, sem alterar a entidade real.
        ReflectionTestUtils.setField(booking, "id", ID);
        booking.setStatus(status);
        return booking;
    }

    private List<String> simulatePersistence() {
        List<String> states = new ArrayList<>();
        when(repository.save(any(Booking.class))).thenAnswer(invocation -> {
            Booking booking = invocation.getArgument(0);
            states.add(booking.getStatus());
            if (booking.getId() == null) {
                ReflectionTestUtils.setField(booking, "id", ID);
            }
            return booking;
        });
        return states;
    }

    private PaymentGateway.PaymentResponse payment(String status) {
        return new PaymentGateway.PaymentResponse("payment-unit", ID, status, CORRELATION);
    }
}
