# 0024 — Let the pool limit the work, end every wait, and finish what was begun

- **Status:** accepted
- **Date:** 2027-01-02
- **Step:** 4.2 Resilience and runtime behaviour

## Context

Containers are stopped and replaced all the time: by deployments, by autoscaling, by a broken host. The plan asks for a
graceful shutdown, useful probes, timeouts, a pool size that fits virtual threads, and memory settings. ADR 0020 left a
question open: slow exports could occupy all database connections.

## Options considered

| Question | Options (chosen in bold) | Why |
|---|---|---|
| Pool size | **10 per instance** / as many as requests | PostgreSQL works on about as many queries at once as it has cores; more only take turns. RDS `t4g.micro` has 2 |
| A request finds no free connection | **error after 5 s** / 30 s (Hikari's default) | Nobody waits that long, and the queue would only grow |
| Too many exports | **4 at once; the next waits up to 10 s, then 503** / limit per user / a second pool | The wait costs a virtual thread, which is almost nothing. A second pool means more connections |
| Database check | **our own indicator** / Spring Boot's | Spring Boot's has no time limit: with a database that hangs, the probe hung for 30 s |
| Schema check | **our own query** / Flyway's API / only Hibernate's `validate` | `validate` sees no policies and indexes. Flyway's `info()` is a lot of work for a probe |
| Memory of the heap | **60% of the limit** / the usual 75% / `-Xmx` | Measured, see below. A percentage fits every size of container |
| Load during the shutdown | **a Node script** / Gatling | See below |

## Decision

- **Shutdown.** `SIGTERM` → readiness `OUT_OF_SERVICE` → no new requests → up to 20 s for running ones, exports too → exit
  code 143. Whoever stops the container must wait longer than that: `stop_grace_period: 30s` in Compose. Docker's default is
  10 s, which would have cut our 20 s short.
- **Liveness asks for nothing outside the process.** A restart doesn't repair a database, and would stop all instances at
  once.
- **Readiness = accepting requests + database + schema.** Every migration in the app must have been applied. A schema that is
  *newer* is fine, or the old version would stop working in the middle of each deployment. After the first success the
  schema isn't asked for again.
- **Starting needs the database.** Hibernate compares its entities with the tables and the app exits if it can't. That is the
  orchestrator's case: it starts the app again.
- **The pool limits the work, not the threads.** A virtual thread costs almost nothing, so thousands of requests may wait, but
  only 10 use the database. No request needs a second connection while it has one (`ConnectionPoolIT` runs with a single
  one), so they can't block each other for ever.
- **Every wait has an end:**

| Wait | Limit | Where |
|---|---|---|
| for a free connection | 5 s | `spring.datasource.hikari.connection-timeout` |
| to connect to PostgreSQL | 5 s | `connectTimeout` |
| for the answer to a probe | 2 s, after a connection was found | `DatabaseHealthIndicator` |
| for a query | 5 s; 60 s for the large statements of imports, restores and account deletion | `statement_timeout` of the role `budget_app`, `SET LOCAL` |
| for a database that is gone | 75 s without a byte, which must be longer than any statement | `socketTimeout`; off in the `migrate` process |
| for the identity provider | connect 2 s, answer 5 s | `ProviderCalls`; for its keys, two system properties in the image |
| for the rest of a request | 20 s without a byte | `server.tomcat.connection-timeout` |
| for an export | 2 min | `spring.mvc.async.request-timeout` (ADR 0020) |

- **Idle connections live longer in the app (75 s) than in the proxy (60 s)**, so the proxy never sends a request on a
  connection that the app is closing. That would be a 502 now and then, without a trace in the app's log.
- **JVM flags.** In the image, because they are right everywhere: `-XX:AOTCache`, `-XX:+ExitOnOutOfMemoryError` (a JVM without
  memory half works; a new one works) and the two timeouts. From the deployment, in `JAVA_TOOL_OPTIONS`:
  `-XX:MaxRAMPercentage=60`. The container has 1 GB, as the task on AWS will. With less than 2 CPUs or 1792 MB the JVM chooses
  the Serial collector by itself; Step 4.3 measures whether its pauses matter.
- **60%, not the usual 75%.** Besides the heap, the app needs about 225 MB after the start and 300 MB after the E2E suite
  (classes, compiled code, threads). With 75% of 1 GB, a full heap left 20 MB: sooner or later the kernel would have killed the
  app. With 60%, about 108 MB are left, also for the small JVM of the health check. The heap needs about 70 MB when idle.
- **No swap** (`memswap_limit`). With `mem_limit` alone, Docker allows as much swap on top. The first measurement
  looked fine only because 877 MB were in swap. Fargate has none.
- **The load comes from a script (`pnpm stack:resilience`), not from Gatling**, which the plan mentions for this step but
  introduces in the next. The script holds a database lock, so it knows for certain which requests are running at the
  `SIGTERM`; random load would hit that moment only by luck. It runs in CI.

## Consequences

- **Requests that arrive after the `SIGTERM` fail** if there is only one instance: Caddy answers 502 until the new one is
  ready. With two or more, the load balancer must stop sending first. ECS takes the task out of the target group before it
  stops it. Kubernetes does both at the same time, so Step 7.1 needs a `preStop` sleep of some seconds, and
  `terminationGracePeriodSeconds` above 20 s plus that sleep.
- An export that runs longer than 20 s after the `SIGTERM` breaks off, visibly (ADR 0020).
- **On ECS, a task that fails the load balancer's check is replaced, not only left alone.** With readiness as that check, a
  database outage would restart all tasks over and over. Step 6.4 has to decide (open question in the tracker).
- All instances together need `DB_POOL_SIZE` × instances connections, during a deployment about twice as many. That must stay
  below `max_connections` (about 100 on a `t4g.micro`).
- One user with four slow downloads can make others wait for *their exports* for up to 2 minutes. The rest of the app goes on
  working, which was the point.
- An export that is refused with 503 is in the audit log as `DATA_EXPORTED`, because that is written first (ADR 0020).
- **A busy pool looks like a dead database.** The probe takes its connection from the same pool. If all are in use for more than
  5 s, the instance is not ready although PostgreSQL is fine, and with equal load all instances at once. Accepted for now:
  such an instance can't serve anybody either. Step 4.3 shows how close real load comes.
- While the database hangs, a probe takes up to about 5 s to say so. Probes have shorter timeouts and count that as failed.

## Learn more

- [Spring Boot — Graceful shutdown](https://docs.spring.io/spring-boot/reference/web/graceful-shutdown.html)
- [Spring Boot — Kubernetes probes](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html#actuator.endpoints.kubernetes-probes)
- [HikariCP — About pool sizing](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing)
- [JEP 444 — Virtual threads](https://openjdk.org/jeps/444)
- [Kubernetes — Termination of Pods](https://kubernetes.io/docs/concepts/workloads/pods/pod-lifecycle/#pod-termination)
- [Amazon ECS — Task lifecycle](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task-lifecycle-explanation.html)
