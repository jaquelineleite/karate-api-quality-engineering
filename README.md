# Karate API Quality Engineering

Projeto prático de **Quality Engineering para APIs REST**, utilizando Karate Framework, Java, Maven, JUnit 5, k6 e GitHub Actions.

O objetivo não é apenas automatizar endpoints, mas demonstrar decisões de engenharia relacionadas a **risco, independência dos testes, reutilização, contratos, dados de teste, performance e Quality Gates no CI/CD**.

## Stack

- Java 21
- Karate Framework
- Maven
- JUnit 5
- Gherkin / BDD
- k6
- Git
- GitHub Actions
- Restful Booker API

## Estratégia de testes

| Tipo | Objetivo |
|---|---|
| Health Check | Verificar disponibilidade básica da API |
| Autenticação | Validar geração de token |
| Funcional | Validar criação e comportamento das reservas |
| CRUD | Validar Create, Read, Update e Delete |
| Contrato | Validar estrutura e tipos das respostas |
| Negativo | Validar recursos inexistentes e operações não autorizadas |
| Data-driven | Executar o mesmo comportamento com diferentes massas |
| Smoke | Fornecer feedback rápido sobre fluxos críticos |
| Regressão | Validar cenários relevantes antes da integração |
| Performance Smoke | Validar taxa de erro e tempo de resposta |

## Estrutura

```text
karate-api-quality-engineering/
├── .github/
│   └── workflows/
│       └── quality-gate.yml
├── docs/
│   ├── architecture.md
│   └── test-strategy.md
├── performance/
│   └── k6/
│       ├── smoke.js
│       └── load.js
├── src/
│   └── test/
│       ├── java/
│       │   └── runners/
│       │       ├── RegressionRunner.java
│       │       └── SmokeRunner.java
│       └── resources/
│           ├── data/
│           │   └── booking-payload.json
│           ├── features/
│           │   ├── auth/
│           │   ├── booking/
│           │   ├── common/
│           │   ├── contracts/
│           │   ├── datadriven/
│           │   ├── health/
│           │   └── negative/
│           ├── schemas/
│           │   └── booking-schema.json
│           └── karate-config.js
├── pom.xml
└── README.md
```

## Decisões de arquitetura

A suíte foi estruturada para evitar dependências desnecessárias entre testes.

Sempre que possível, os cenários:

- criam os próprios dados;
- capturam IDs dinamicamente;
- evitam registros previamente existentes;
- reutilizam payloads e schemas;
- compartilham autenticação de forma controlada.

Um payload base de reserva está externalizado em:

```text
src/test/resources/data/booking-payload.json
```

Os cenários alteram somente os campos necessários para seu contexto.

Isso reduz duplicação sem introduzir abstrações desnecessárias ao Karate.

## Fluxo CRUD

O cenário CRUD representa uma jornada integrada:

```text
CREATE
  ↓
READ
  ↓
UPDATE
  ↓
READ AFTER UPDATE
  ↓
DELETE
  ↓
CONFIRM 404
```

O `bookingId` é capturado dinamicamente durante a execução.

Assim, o teste não depende de um registro previamente existente no ambiente.

## Autenticação e configuração

A obtenção do token foi isolada em uma feature reutilizável:

```gherkin
* def auth = callonce read('classpath:features/common/get-token.feature')
* def token = auth.token
```

O `karate-config.js` centraliza configurações utilizadas pela suíte.

A URL base e as credenciais podem ser fornecidas por propriedades ou variáveis de ambiente, permitindo alterar o contexto de execução sem modificar os cenários.

## Testes de contrato

Os contratos são externalizados em schemas reutilizáveis.

Exemplo:

```gherkin
* def bookingSchema = read('classpath:schemas/booking-schema.json')
And match response == bookingSchema
```

Essa abordagem permite identificar alterações estruturais ou de tipos que possam impactar consumidores da API.

## Execução

### Pré-requisitos

- Java 21
- Maven
- k6

### Suíte completa

A suíte padrão inclui os testes da Restful Booker, a integração Booking/Payment/PIX,
os testes de concorrência PIX e o runner paralelo. Antes de executá-la, compile os
microsserviços e suba o ambiente local:

```bash
mvn -f microservices/booking-service/pom.xml clean package -DskipTests
mvn -f microservices/payment-service/pom.xml clean package -DskipTests
mvn -f microservices/pix-service/pom.xml clean package -DskipTests
docker compose -f infrastructure/docker-compose.yml up -d --build postgres payment-service pix-service booking-service
```

Após os endpoints de saúde dos serviços nas portas 8081, 8082 e 8083 responderem
com sucesso:

```bash
mvn clean test
python3 scripts/validate_test_reports.py full
docker compose -f infrastructure/docker-compose.yml down -v
```

O último comando remove o volume do banco do laboratório. Use somente no
ambiente local descartável. Python 3 é necessário para validar os relatórios.
Os runners Smoke e Regression permanecem selecionáveis por `-Dtest`, evitando
repetição desses cenários na descoberta padrão do Maven.

### Smoke

```bash
mvn test -Dtest=SmokeRunner
```

### Regressão

```bash
mvn test -Dtest=RegressionRunner
```

### Contrato

```bash
mvn test -Dtest=ContractTest
```

### Cenários negativos

```bash
mvn test -Dtest=NegativeTest
```

## Performance com k6

### Smoke

```bash
k6 run performance/k6/smoke.js
```

### Carga controlada

```bash
k6 run performance/k6/load.js
```

Os testes utilizam thresholds objetivos para avaliar comportamento não funcional.

Testes agressivos de stress, spike ou endurance não são executados contra a infraestrutura pública utilizada pelo laboratório.

Esses cenários devem ser executados somente em ambientes autorizados e controlados.

## Integração entre microsserviços

O projeto inclui um laboratório de integração para validar comunicação entre serviços, persistência, contratos e rastreabilidade distribuída.

Karate / JUnit
      |
      | REST + X-Correlation-ID
      v
Booking Service
      |
      +------> PostgreSQL
      |
      +------> Payment Service

O Booking Service persiste a reserva no PostgreSQL e realiza uma chamada HTTP ao Payment Service. Quando o pagamento é aprovado, a reserva assume o status CONFIRMED.

O mesmo X-Correlation-ID é propagado entre os serviços e registrado nos logs, permitindo rastrear a requisição durante todo o fluxo.

Também foi validado o cenário de indisponibilidade do serviço de pagamento. Nesse caso, a reserva permanece persistida com status controlado PAYMENT_FAILED.

Os testes Karate validam contrato, persistência, integração Booking -> Payment, status de negócio e propagação do X-Correlation-ID.

Execução do ambiente:

    docker compose -f infrastructure/docker-compose.yml up -d --build
    mvn test -Dtest=MicroservicesRunner
    docker compose -f infrastructure/docker-compose.yml down -v

## Quality Gate

O workflow executa as verificações abaixo:

| Job | Pull Request para main | Push na main |
|---|---|---|
| Java Unit Tests Gate | Sim | Sim |
| Karate Regression Gate | Sim | Sim |
| Karate Full API Suite | Sim | Sim |
| Microservices Integration Gate | Sim | Sim |
| k6 Performance Smoke | Não | Sim |

O gate Java executa as suítes JUnit 5 e Mockito de cada microsserviço sem
Docker ou banco de dados. Os relatórios Surefire são publicados no artefato
`java-unit-reports`. Veja [testes unitários e decisões de design](docs/unit-tests.md).

Os jobs de integração e suíte completa aguardam Booking, Payment e PIX ficarem
saudáveis. O job dedicado de integração mantém evidências independentes dos
riscos bancários, mesmo com esses testes também presentes na suíte completa.

O Surefire inclui explicitamente os runners de microsserviços que não terminam
em `Test`. Além do resultado do Maven, o validador
`scripts/validate_test_reports.py` exige relatórios JUnit dos runners obrigatórios
com quantidade mínima de testes e sem falhas, erros ou ignorados. Os mínimos
foram definidos a partir da execução auditada de 04/11/2026 e não são novos
resultados medidos.

Os relatórios Karate e Surefire são publicados como artefatos, inclusive quando
há falhas. A revisão deve ocorrer somente após os jobs aplicáveis aprovarem.
Para impedir tecnicamente um merge com CI reprovado, configure checks
obrigatórios na proteção da branch main; esta configuração não é alterada
pelo workflow.

## Troubleshooting real do pipeline

Durante a evolução do projeto, uma execução do GitHub Actions apresentou:

```text
Error: spawn k6 ENOENT
```

Os testes Karate haviam passado.

A investigação mostrou que a falha não estava na aplicação nem na automação funcional: o runner não possuía o executável do k6 disponível.

O pipeline foi corrigido para instalar o k6 antes da execução.

Esse caso demonstra a importância de classificar corretamente falhas entre:

- aplicação;
- automação;
- dados;
- ambiente;
- dependências;
- infraestrutura de CI/CD.

Retry não deve ser utilizado como primeira resposta para mascarar instabilidade. A causa raiz deve ser investigada.

## Banco de dados

A Restful Booker é uma API pública e não disponibiliza acesso à camada de persistência.

Adicionar um banco local sem relação com o sistema testado criaria uma validação artificial e aumentaria a complexidade sem elevar a cobertura real.

Por isso, este laboratório valida as interfaces efetivamente disponibilizadas pelo sistema.

## Princípios aplicados

- priorização baseada em risco;
- independência dos testes;
- criação e controle da própria massa;
- redução de IDs fixos;
- reutilização sem abstração excessiva;
- validações funcionais e de contrato;
- cenários positivos e negativos;
- testes data-driven;
- separação entre funcional e performance;
- Quality Gates no CI/CD;
- evidências para investigação;
- prevenção de falsos positivos;
- investigação de causa raiz;
- uso responsável de testes não funcionais.

## Documentação

A estratégia e as decisões arquiteturais estão detalhadas em:

- `docs/test-strategy.md`
- [Contratos de APIs, compatibilidade e teste do consumidor](docs/contract-tests.md)
- `docs/architecture.md`

## Evoluções possíveis

- mocks para dependências externas;
- paralelismo com isolamento de massa;
- ampliação dos contratos;
- relatórios consolidados;
- observabilidade e correlation IDs;
- execução programada de regressão.

## Sistema utilizado

O projeto utiliza a **Restful Booker API** como sistema público para estudo e demonstração de práticas de Quality Engineering.