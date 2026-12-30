package br.com.jaqueline.booking.service;

import br.com.jaqueline.booking.service.port.PaymentGateway;
import br.com.jaqueline.booking.domain.Booking;
import br.com.jaqueline.booking.repository.BookingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class BookingService {

    private static final Logger log =
            LoggerFactory.getLogger(BookingService.class);

    private final BookingRepository repository;
    private final PaymentGateway paymentGateway;

    public BookingService(
            BookingRepository repository,
            PaymentGateway paymentGateway) {
        this.repository = repository;
        this.paymentGateway = paymentGateway;
    }

    public Booking create(Booking booking, Long testDelayMs) {

        booking.setStatus("PENDING");
        Booking created = repository.save(booking);

        log.info(
                "Calling payment-service bookingId={} correlationId={}",
                created.getId(),
                created.getCorrelationId()
        );

        try {

            PaymentGateway.PaymentResponse payment =
                    paymentGateway.processPayment(
                            created.getId(),
                            created.getTotalPrice(),
                            created.getCorrelationId(),
                            testDelayMs
                    );

            log.info(
                    "Payment response bookingId={} paymentId={} status={} correlationId={}",
                    created.getId(),
                    payment.paymentId(),
                    payment.status(),
                    payment.correlationId()
            );

            applyPaymentResult(created, payment);

        } catch (Exception exception) {

            log.error(
                    "Payment service unavailable bookingId={} correlationId={} error={}",
                    created.getId(),
                    created.getCorrelationId(),
                    exception.getMessage()
            );

            created.setStatus("PAYMENT_UNKNOWN");
        }

        return repository.save(created);
    }


    public Optional<Booking> retryPayment(Long bookingId) {
        Optional<Booking> found = repository.findById(bookingId);

        if (found.isEmpty()) {
            return Optional.empty();
        }

        Booking booking = found.get();

        if (!"PAYMENT_UNKNOWN".equals(booking.getStatus())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "Only PAYMENT_UNKNOWN bookings can be retried");
        }

        try {
            PaymentGateway.PaymentResponse payment =
                    paymentGateway.processPayment(
                            booking.getId(),
                            booking.getTotalPrice(),
                            booking.getCorrelationId(),
                            null
                    );

            applyPaymentResult(booking, payment);

        } catch (org.springframework.web.client.RestClientException exception) {
            log.warn(
                    "Payment retry inconclusive bookingId={} error={}",
                    bookingId,
                    exception.getMessage()
            );
            booking.setStatus("PAYMENT_UNKNOWN");
        }

        return Optional.of(repository.save(booking));
    }

    private void applyPaymentResult(Booking booking, PaymentGateway.PaymentResponse payment) {
        booking.setStatus("APPROVED".equals(payment.status())
                ? "CONFIRMED"
                : "PAYMENT_FAILED");
    }

    public Optional<Booking> findById(Long id) {
        return repository.findById(id);
    }
}
