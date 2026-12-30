package br.com.jaqueline.booking.service.port;

import java.math.BigDecimal;

/**
 * Porta de saída do domínio de reservas para o processamento de pagamentos.
 * A implementação HTTP permanece isolada na camada de cliente.
 */
public interface PaymentGateway {

    PaymentResponse processPayment(
            Long bookingId,
            BigDecimal amount,
            String correlationId,
            Long testDelayMs);

    record PaymentResponse(
            String paymentId,
            Long bookingId,
            String status,
            String correlationId) {
    }
}
