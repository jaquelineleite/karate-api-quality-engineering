@microservices @integration
Feature: Integração entre Booking Service e Payment Service

  Background:
    * url bookingServiceUrl
    * def bookingSchema = read('classpath:schemas/microservices/booking-response.json')
    * def correlationId = 'karate-' + java.util.UUID.randomUUID()
    * def requestPayload = ({ customerName: cliente, totalPrice: Number(valor) })

  @contract
  Scenario Outline: Confirmar reserva após pagamento aprovado

    Given path 'bookings'
    And header Content-Type = 'application/json'
    And header X-Correlation-ID = correlationId
    And request requestPayload
    When method post
    Then status 201
    And match header Content-Type contains 'application/json'
    And match header Location == '/bookings/' + response.id
    And match response contains bookingSchema

    And match header X-Correlation-ID == correlationId
    And match response.id == '#number'
    And match response.customerName == '<cliente>'
    And match response.totalPrice == <valor>
    And match response.status == 'CONFIRMED'
    And match response.correlationId == correlationId

    * def bookingId = response.id

    Given path 'bookings', bookingId
    And header X-Correlation-ID = correlationId
    When method get
    Then status 200
    And match header Content-Type contains 'application/json'
    And match response contains bookingSchema

    And match header X-Correlation-ID == correlationId
    And match response.id == bookingId
    And match response.status == 'CONFIRMED'
    And match response.correlationId == correlationId
    And match response.createdAt == '#string'

    Examples:
      | cliente             | valor |
      | Karate Paralelo 01  | 850   |
      | Karate Paralelo 02  | 950   |
      | Karate Paralelo 03  | 1050  |
