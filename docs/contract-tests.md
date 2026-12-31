# Testes de contrato — APIs e microsserviços

## Objetivo e limites

Evitar regressões em estruturas, tipos, headers, códigos HTTP e compatibilidade do contrato consumido. Os serviços Booking, Payment e PIX pertencem a um laboratório; PIX não realiza liquidação bancária e não é chamado por Booking. Não é um sistema do Santander.

O contrato externo Restful Booker já era validado em `features/contracts/booking-contract.feature`. A evolução reutiliza cenários existentes de integração e idempotência, sem duplicar fluxos funcionais. A API pública mantém a validação exata de seu schema já existente.

## Estratégia

| Serviço / relação | Contrato validado | Ferramenta e evidência esperada |
|---|---|---|
| Booking | HTTP 201/200, Location, Content-Type, Correlation ID, campos requeridos e estado | Karate; três exemplos existentes de integração |
| Payment | HTTP 200, UUID, bookingId numérico, estado, semântica de correlação no replay, erros 400/409 | Karate; schemas reutilizáveis e cenários existentes |
| PIX | HTTP 201/200, UUID, dados, valor numérico, correlação opcional, erros 404/409 | Karate; cenários existentes de criação, consulta e conflitos |
| Payment e PIX | Objeto JSON no lugar de um número deve retornar 400 com contrato de erro | Dois novos cenários Karate |
| Booking → Payment | Método, caminho, headers, serialização do payload, desserialização, campo adicional, 409 e tipo incompatível | Quatro testes JUnit do adaptador HTTP com dublê local |

### Compatibilidade

Os schemas Karate internos são aplicados com `match response contains schema`: campos extras de primeiro nível são tolerados; campos obrigatórios ausentes ou com tipo incorreto falham. O campo PIX correlationId é opcional/nulo por contrato; quando enviado no POST, o retorno deve preservá-lo. Booking createdAt já era opcional na criação e obrigatório na consulta por asserção específica.

O contrato do Payment diferencia o header da tentativa atual (X-Correlation-ID) do identificador original persistido no corpo ao repetir a mesma chave. A chave idempotente do consumidor Booking é derivada de bookingId. O retorno com metadado adicional também é exercitado no cliente Java real, não somente em uma comparação de JSON.

O envelope de erro compartilhado descreve status, error e path; não exige mensagens de exceção, timestamps ou outros campos variáveis de implementação. Para o endpoint Booking com 404 sem corpo, não se presume o mesmo envelope.

### Contratos de consumidor e provedor

`PaymentClientContractTest` executa o adaptador real do Booking contra um servidor HTTP local de porta dinâmica. A resposta é controlada para verificar compatibilidade e falhas de conversão sem depender de um Payment em execução. Os testes Karate verificam o provedor Payment real no Docker Compose.

Essa combinação é uma verificação de contrato orientada ao consumidor e validação do provedor, mas **não** é Pact/Spring Cloud Contract, um broker de contratos nem certificação automática de compatibilidade entre versões publicadas. A fixture é mantida no teste Java e o schema Karate nos recursos; a revisão de mudanças de contrato deve alinhar ambos. Não há garantia de tolerância a todos os tipos de alteração; ausência de campos na resposta do consumidor não é validada explicitamente pelo adaptador atual.

### Execução e CI

```bash
# Contrato do consumidor (sem PostgreSQL)
mvn -f microservices/booking-service/pom.xml test -Dtest=PaymentClientContractTest

# Contratos dos provedores (subir PostgreSQL e os três serviços antes)
mvn test -Dtest=MicroservicesRunner -Dkarate.options="--tags @contract"

# Garantia de todos os testes funcionais, com os dois casos novos
mvn clean test -Dtest=MicroservicesRunner,MicroservicesParallelRunner,PixConcurrencyTest
python3 scripts/validate_test_reports.py integration
```

Os gates existentes executam os novos testes: Booking Unit exige mais uma classe com quatro métodos; integração e suíte completa exigem pelo menos 34 casos no MicroservicesRunner. O runner paralelo de três cenários permanece inalterado. O Quality Gate publica relatórios Surefire e Karate. As contagens são critérios de aceite previstos até a execução real; não representam percentual de cobertura.

## Próximas melhorias possíveis, fora deste PR

- Validação explícita dos campos obrigatórios recebidos pelo adaptador Java (ausência e valor nulo).
- Contrato OpenAPI versionado e análise de breaking changes entre versões.
- Publicação e negociação automatizada de contratos entre times independentes, se o projeto justificar o custo.
