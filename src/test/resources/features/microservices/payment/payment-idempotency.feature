@microservices @payment @idempotency
Feature: Validar idempotência do Payment Service

  Background:
    * url paymentServiceUrl
    * def correlationId = 'karate-' + java.util.UUID.randomUUID()
    * def idempotencyKey = 'payment-' + java.util.UUID.randomUUID()
    * def payload = { bookingId: 1001, amount: 850.00 }
    * def paymentSchema = read('classpath:schemas/microservices/payment-response.json')
    * def errorSchema = read('classpath:schemas/microservices/error-response.json')

  @contract
  Scenario: Repetir pagamento com a mesma chave não gera nova transação
    Given path 'payments'
    And header X-Correlation-ID = correlationId
    And header X-Idempotency-Key = idempotencyKey
    And request payload
    When method post
    Then status 200
    And match header Content-Type contains 'application/json'
    And match header X-Correlation-ID == correlationId
    And match response contains paymentSchema
    And match response.status == 'APPROVED'
    And match response.bookingId == payload.bookingId
    And match response.correlationId == correlationId
    * def originalPaymentId = response.paymentId
    * def retryCorrelationId = 'retry-' + java.util.UUID.randomUUID()

    Given path 'payments'
    And header X-Correlation-ID = retryCorrelationId
    And header X-Idempotency-Key = idempotencyKey
    And request payload
    When method post
    Then status 200
    And match header Content-Type contains 'application/json'
    And match header X-Correlation-ID == retryCorrelationId
    And match response contains paymentSchema
    And match response.paymentId == originalPaymentId
    And match response.bookingId == payload.bookingId
    And match response.status == 'APPROVED'
    And match response.correlationId == correlationId

  @contract
  Scenario: Reutilizar chave com valor diferente retorna conflito
    Given path 'payments'
    And header X-Idempotency-Key = idempotencyKey
    And request payload
    When method post
    Then status 200

    Given path 'payments'
    And header X-Idempotency-Key = idempotencyKey
    And request { bookingId: 1001, amount: 950.00 }
    When method post
    Then status 409
    And match header Content-Type contains 'application/json'
    And match response contains errorSchema
    And match response contains { status: 409, error: 'Conflict', path: '/payments' }

  @contract
  Scenario: Pagamento sem chave de idempotência é rejeitado
    Given path 'payments'
    And request payload
    When method post
    Then status 400
    And match response contains errorSchema
    And match response contains { status: 400, error: 'Bad Request', path: '/payments' }

  Scenario: Pagamento com valor negativo é rejeitado
    Given path 'payments'
    And header X-Idempotency-Key = idempotencyKey
    And request { bookingId: 1001, amount: -10 }
    When method post
    Then status 400

  @contract
  Scenario: Rejeitar formato incompatível do campo bookingId
    Given path 'payments'
    And header X-Idempotency-Key = idempotencyKey
    And header Content-Type = 'application/json'
    And request { bookingId: { id: 1001 }, amount: 850 }
    When method post
    Then status 400
    And match header Content-Type contains 'application/json'
    And match response contains errorSchema
    And match response contains { status: 400, error: 'Bad Request', path: '/payments' }
