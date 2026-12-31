# Testes unitários Java — JUnit 5 e Mockito

## Objetivo

Proteger as regras de negócio dos três microsserviços em uma camada rápida,
determinística e independente de HTTP, Docker, banco e contexto Spring.

Este PR complementa os testes Karate existentes; não reimplementa as features.
As mesmas regras críticas podem ser verificadas em níveis distintos, com
objetivos diferentes.

## Design e decisões técnicas

- **Inversão de dependência (DIP):** BookingService depende da porta
  PaymentGateway. PaymentClient implementa a porta e mantém o transporte REST.
  O serviço não depende da implementação HTTP concreta.
- **Responsabilidade única (SRP):** a decisão sobre o estado da reserva fica no
  serviço; o adaptador continua responsável pela comunicação HTTP. A conversão
  de estado aprovada/recusada é reutilizada entre criação e retentativa.
- **Encapsulamento:** não foram criados setters apenas para os testes. O
  identificador gerado pelo JPA é simulado no teste unitário da reserva com
  ReflectionTestUtils; os objetos de domínio reais continuam encapsulados.
- **Clean Code:** nomes orientados a comportamento, Arrange/Act/Assert,
  constantes de massa e parametrização de entradas semelhantes.
- **Dublês:** Mockito substitui os repositórios e a porta de pagamentos.
  ArgumentCaptor verifica dados enviados à persistência; InOrder verifica a
  ordem da persistência inicial, solicitação de pagamento e atualização.

Não foi feita uma refatoração geral dos serviços ou do modelo de domínio.
Não se afirma conformidade integral com todos os princípios SOLID.

## Matriz de cobertura unitária planejada

| Módulo | Risco / comportamento | Casos previstos |
|---|---|---:|
| Booking | Aprovação e recusa; persistir antes do pagamento | 2 |
| Booking | Timeout e falha da persistência inicial | 2 |
| Booking | Reserva inexistente e bloqueio de retentativa em estados indevidos | 4 |
| Booking | Recuperação aprovada/recusada e novo timeout | 3 |
| Payment | Criação, validação de entrada, repetição e payload divergente | 12 |
| Payment | Recuperação, conflito de payload e propagação de falha de integridade simulada | 3 |
| PIX | Criação, entrada inválida, idempotência e divergência de campos | 19 |
| PIX | Recuperação, conflito e propagação de falha de integridade simulada | 3 |
| PIX | Consulta existente e inexistente | 2 |
| **Total** | **Casos previstos, incluindo parametrizações** | **50** |

Os mínimos planejados são 11 (Booking), 15 (Payment) e 24 (PIX). A contagem
inclui as invocações dos testes parametrizados. Não representa uma execução
confirmada: os resultados reais devem ser verificados nos logs e relatórios
Surefire do GitHub Actions.

## Execução

Com Java 21 e Maven, a partir da raiz do repositório:

```bash
mvn -B -f microservices/booking-service/pom.xml clean test -DfailIfNoTests=true
mvn -B -f microservices/payment-service/pom.xml clean test -DfailIfNoTests=true
mvn -B -f microservices/pix-service/pom.xml clean test -DfailIfNoTests=true
```

Validação adicional dos relatórios:

```bash
python3 scripts/validate_test_reports.py booking-unit --reports-dir microservices/booking-service/target/surefire-reports
python3 scripts/validate_test_reports.py payment-unit --reports-dir microservices/payment-service/target/surefire-reports
python3 scripts/validate_test_reports.py pix-unit --reports-dir microservices/pix-service/target/surefire-reports
```

O job Java Unit Tests Gate executa os comandos antes do merge e em push
na main. O artefato java-unit-reports contém os relatórios dos três módulos,
inclusive em falha quando disponíveis. O validador falha em caso de ausência
do relatório obrigatório, contagem insuficiente, falha, erro ou teste ignorado.

## Limites e relação com a integração

- Nenhum teste unitário comprova unicidade física, transação concorrente,
  comportamento do JPA em execução real, liquidação de PIX ou capacidade.
- A exceção de integridade é simulada para testar o fluxo de recuperação;
  a concorrência real continua sendo responsabilidade do teste de integração.
- O PaymentClient continua sendo exercitado pela suíte Booking/Payment.
- Não foram alterados endpoints, payloads, códigos HTTP ou massas de Karate.
- Não foi medido percentual de cobertura estrutural (JaCoCo); a matriz mapeia
  riscos e casos, não cobertura de linhas.

## Perguntas de revisão técnica

1. Por que mockar PaymentGateway em vez de iniciar o Payment Service?
   Porque o objetivo é validar a decisão isolada do Booking e controlar
   falhas de dependência. A integração continua necessária para HTTP e dados.
2. O teste de conflito simulado prova que duas transações nunca duplicam?
   Não. Ele prova como o código responde à exceção; a restrição real e o
   comportamento simultâneo precisam ser validados em PostgreSQL.
3. Como evitamos que um teste passe sem executar a lógica esperada?
   Usamos asserts de estado e de interação, o failIfNoTests do Maven e a
   validação dos relatórios obrigatórios.
