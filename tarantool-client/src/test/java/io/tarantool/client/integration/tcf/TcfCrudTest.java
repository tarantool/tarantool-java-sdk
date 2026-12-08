/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client.integration.tcf;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import dev.failsafe.Failsafe;
import dev.failsafe.RetryPolicy;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.shaded.org.awaitility.Awaitility;
import org.testcontainers.utility.DockerImageName;

import io.tarantool.balancer.exceptions.NoAvailableClientsException;
import io.tarantool.client.crud.TarantoolCrudClient;
import io.tarantool.client.crud.TarantoolCrudSpace;
import io.tarantool.client.factory.TarantoolFactory;
import io.tarantool.client.integration.Person;
import io.tarantool.core.connection.exceptions.ConnectionClosedException;
import io.tarantool.core.connection.exceptions.ConnectionException;
import io.tarantool.core.exceptions.BoxError;
import io.tarantool.core.protocol.requests.IProtoConstant;
import io.tarantool.core.utils.CFUtils;
import io.tarantool.mapping.Tuple;
import io.tarantool.mapping.slash.errors.TarantoolSlashErrorsException;
import io.tarantool.pool.InstanceConnectionGroup;
import io.tarantool.pool.availability.tcf.TcfHeartbeatOpts;
import io.tarantool.pool.availability.tcf.config.TcfConnectionGroup;
import io.tarantool.pool.availability.tcf.config.TcfConnectionGroups;

public class TcfCrudTest {

  private static final String C1_R1_NAME = "cluster1:router-001-a";

  private static final int C1R1Port = 3301;
  private static final int C1R2Port = 3306;
  private static final int C2R1Port = 13301;
  private static final int C2R2Port = 13306;

  private static final int C1HttpPort = 8081;
  private static final int C2HttpPort = 18081;

  private static final String DML_USER = "tcf-dml";
  private static final String DML_PWD = "SuPPerSECreT_PAssw0rd2";

  private static final String TCF_ADMIN_USER = "client";
  private static final String TCF_ADMIN_PWD = "secret";

  private static final DockerImageName IMAGE =
      DockerImageName.parse(
          System.getenv().getOrDefault("TARANTOOL_REGISTRY", "")
              + "tarantool-java-sdk/tcf-stand:0.14.0");

  private static final Duration DEFAULT_RECONNECT_AFTER = Duration.ofSeconds(1);
  private static final Duration DEFAULT_AWAIT_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration DEFAULT_PING_INTERVAL = Duration.ofMillis(500);
  private static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(100);
  private static final String SPACE = "person";

  private static final int TCF_DML_BLOCKED_ERROR_CODE = 511;
  private static final int ACCESS_DENIED_ERROR_CODE = 42;

  private static GenericContainer<?> createTcfContainer() {
    return new GenericContainer<>(IMAGE)
        .withExposedPorts(C1R1Port, C1R2Port, C2R1Port, C2R2Port, C1HttpPort, C2HttpPort);
  }

  /**
   * Verifies that the connection is established to the active cluster and that data is inserted
   * into it.
   */
  @Test
  void testActiveClusterNodes() throws Exception {
    try (GenericContainer<?> tcf = createTcfContainer()) {
      tcf.start();

      final int tupleCount = 100;
      final List<InstanceConnectionGroup> settings =
          TcfConnectionGroups.ofActive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C1R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag("C1R1")
                          .withConnectionCount(1)))
              .build();

      try (TarantoolCrudClient client =
          TarantoolFactory.crud()
              .withReconnectAfter(DEFAULT_RECONNECT_AFTER.toMillis())
              .withConnectionGroups(settings)
              .build()) {

        final TarantoolCrudSpace space = client.space(SPACE);
        awaitUntilTcfIsReady(client, DEFAULT_AWAIT_TIMEOUT);

        final List<Person> tuples = generateTuples(tupleCount, "A");
        List<CompletableFuture<Tuple<Person>>> results = new ArrayList<>();
        tuples.forEach(t -> results.add(space.insert(t, Person.class)));

        CompletableFuture.allOf(results.toArray(new CompletableFuture[] {})).join();
        final List<Person> returned =
            results.stream()
                .map(CompletableFuture::join)
                .map(Tuple::get)
                .collect(Collectors.toList());
        Assertions.assertEquals(tuples, returned);
      }
    }
  }

  /**
   * Verifies that the client restores the connection after a hard restart of a router in the active
   * cluster.
   */
  @Test
  void testActiveClusterNodesRestore() throws Exception {
    try (GenericContainer<?> tcf = createTcfContainer()) {
      tcf.start();

      final List<InstanceConnectionGroup> settings =
          TcfConnectionGroups.ofActive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C1R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag("C1R1")
                          .withConnectionCount(1)))
              .build();

      try (TarantoolCrudClient client =
          TarantoolFactory.crud()
              .withReconnectAfter(DEFAULT_RECONNECT_AFTER.toMillis())
              .withConnectionGroups(settings)
              .build()) {

        awaitUntilTcfIsReady(client, DEFAULT_AWAIT_TIMEOUT);

        killNode(C1_R1_NAME, tcf);

        awaitUntilTcfIsBroke(client, DEFAULT_AWAIT_TIMEOUT);

        TimeUnit.SECONDS.sleep(5);
        startNode(C1_R1_NAME, tcf);

        awaitUntilTcfIsReady(client, DEFAULT_AWAIT_TIMEOUT);
      }
    }
  }

  /**
   * Verifies that when one router fails, data ingestion continues through the second router of the
   * active cluster.
   */
  @Test
  void testActiveClusterFirstRouterBrokeSendToSecond() throws Exception {
    try (GenericContainer<?> tcf = createTcfContainer()) {
      tcf.start();

      final int tupleCount = 10_000;
      final List<InstanceConnectionGroup> settings =
          TcfConnectionGroups.ofActive(
                  Arrays.asList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C1R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag("C1R1")
                          .withConnectionCount(1),
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C1R2Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag("C1R2")
                          .withConnectionCount(1)))
              .build();

      try (TarantoolCrudClient client =
          TarantoolFactory.crud()
              .withReconnectAfter(DEFAULT_RECONNECT_AFTER.toMillis())
              .withConnectionGroups(settings)
              .build()) {

        final TarantoolCrudSpace space = client.space(SPACE);
        awaitUntilTcfIsReady(client, DEFAULT_AWAIT_TIMEOUT);

        final ScheduledExecutorService replaceService = Executors.newScheduledThreadPool(4);
        try {
          final List<Person> tuples = generateTuples(tupleCount, "A");
          List<CompletableFuture<Tuple<Person>>> results = new CopyOnWriteArrayList<>();

          final RetryPolicy<Tuple<Person>> RETRY_POLICY =
              RetryPolicy.<Tuple<Person>>builder()
                  .handleIf(TcfCrudTest::isTransientException)
                  .withDelay(Duration.ofMillis(200))
                  .withMaxRetries(10)
                  .build();

          AtomicInteger id = new AtomicInteger(0);
          replaceService.scheduleAtFixedRate(
              () -> {
                if (id.get() < tupleCount) {
                  final int id_f = id.getAndIncrement();
                  results.add(
                      Failsafe.with(RETRY_POLICY)
                          .getStageAsync(() -> space.replace(tuples.get(id_f), Person.class)));
                }
              },
              0,
              1,
              TimeUnit.MILLISECONDS);

          killNode(C1_R1_NAME, tcf);

          TimeUnit.SECONDS.sleep(5);

          startNode(C1_R1_NAME, tcf);

          Awaitility.await()
              .atMost(DEFAULT_AWAIT_TIMEOUT)
              .pollInterval(DEFAULT_POLL_INTERVAL)
              .until(() -> results.size() == tupleCount);

          CompletableFuture.allOf(results.toArray(new CompletableFuture[] {})).join();
          final List<Person> returned =
              results.stream()
                  .map(CompletableFuture::join)
                  .map(Tuple::get)
                  .collect(Collectors.toList());
          Assertions.assertEquals(tuples, returned);
        } finally {
          replaceService.shutdownNow();
        }
      }
    }
  }

  /**
   * Verifies that the connector can ingest data into the active cluster while the passive cluster
   * is present in the pool. Then checks that the passive cluster ends up with the same number of
   * rows as the active one.
   */
  @Test
  void testActiveWithPassiveCluster() throws Exception {
    try (GenericContainer<?> tcf = createTcfContainer()) {
      tcf.start();

      final int tupleCount = 100;
      final List<InstanceConnectionGroup> settings =
          TcfConnectionGroups.ofActive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C1R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag("C1R1")
                          .withConnectionCount(1)))
              .addPassive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C2R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag("C2R1")
                          .withConnectionCount(1)))
              .build();

      try (TarantoolCrudClient client =
          TarantoolFactory.crud()
              .withReconnectAfter(DEFAULT_RECONNECT_AFTER.toMillis())
              .withConnectionGroups(settings)
              .build()) {

        final TarantoolCrudSpace space = client.space(SPACE);
        awaitUntilTcfIsReady(client, DEFAULT_AWAIT_TIMEOUT);

        final List<Person> tuples = generateTuples(tupleCount, "A");
        List<CompletableFuture<Tuple<Person>>> results = new ArrayList<>();
        tuples.forEach(t -> results.add(space.insert(t, Person.class)));
        CompletableFuture.allOf(results.toArray(new CompletableFuture[] {})).join();
        Assertions.assertEquals(tupleCount, space.len().join());

        try (TarantoolCrudClient passiveReader =
            TarantoolFactory.crud()
                .withHost(tcf.getHost())
                .withPort(tcf.getMappedPort(C2R1Port))
                .withUser(TCF_ADMIN_USER)
                .withPassword(TCF_ADMIN_PWD)
                .build()) {
          final TarantoolCrudSpace passiveSpace = passiveReader.space(SPACE);
          Awaitility.await()
              .atMost(DEFAULT_AWAIT_TIMEOUT)
              .pollInterval(Duration.ofMillis(500))
              .ignoreExceptions()
              .untilAsserted(() -> Assertions.assertEquals(tupleCount, passiveSpace.len().join()));
        }
      }
    }
  }

  /**
   * Verifies that toggling the clusters removes the formerly active connection from the balancer's
   * available set and makes the formerly passive one active, then toggles back.
   */
  @Test
  void testToggle() throws Exception {
    try (GenericContainer<?> tcf = createTcfContainer()) {
      tcf.start();

      String C1R1 = "C1R1";
      String C2R1 = "C2R1";
      final List<InstanceConnectionGroup> settings =
          TcfConnectionGroups.ofActive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C1R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag(C1R1)
                          .withConnectionCount(1)))
              .addPassive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C2R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag(C2R1)
                          .withConnectionCount(1)))
              .build();

      try (TarantoolCrudClient client =
          TarantoolFactory.crud()
              .withReconnectAfter(DEFAULT_RECONNECT_AFTER.toMillis())
              .withConnectionGroups(settings)
              .build()) {

        final TarantoolCrudSpace space = client.space(SPACE);
        awaitUntilTcfIsReady(client, DEFAULT_AWAIT_TIMEOUT);

        toggle(tcf, C1HttpPort);

        Awaitility.await()
            .atMost(DEFAULT_AWAIT_TIMEOUT)
            .pollInterval(DEFAULT_POLL_INTERVAL)
            .until(
                () ->
                    client.getPool().hasAvailableClients()
                        && client.getPool().get(C1R1, 0) == null
                        && client.getPool().get(C2R1, 0) != null);

        toggle(tcf, C2HttpPort);
        Awaitility.await()
            .atMost(DEFAULT_AWAIT_TIMEOUT)
            .pollInterval(DEFAULT_POLL_INTERVAL)
            .until(
                () ->
                    client.getPool().hasAvailableClients()
                        && client.getPool().get(C1R1, 0) != null
                        && client.getPool().get(C2R1, 0) == null);
      }
    }
  }

  /**
   * Verifies that data ingestion proceeds correctly while the clusters are toggled. During the
   * toggle there may be a transient unavailability that throws NoAvailableClientsException and
   * other exceptions. The test must check that within a reasonable time the toggle completes and
   * ingestion resumes into the new active cluster. Finally it checks that the inserted rows match
   * the expected count and content. All exceptions are collected to make sure there were no
   * duplicate rows or overwrites; the rows that were in flight during the toggle must be delivered
   * afterwards.
   */
  @Test
  void testSendTuplesActiveClusterToggleToPassive() throws Exception {
    try (GenericContainer<?> tcf = createTcfContainer()) {
      tcf.start();

      final int tupleCount = 10_000;
      final String c1r1 = "C1R1";
      final String c2r1 = "C2R1";
      final List<InstanceConnectionGroup> settings =
          TcfConnectionGroups.ofActive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C1R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag(c1r1)
                          .withConnectionCount(10)))
              .addPassive(
                  Collections.singletonList(
                      TcfConnectionGroup.builder()
                          .withAddress(
                              InetSocketAddress.createUnresolved(
                                  tcf.getHost(), tcf.getMappedPort(C2R1Port)))
                          .withUser(DML_USER)
                          .withPassword(DML_PWD)
                          .withHeartbeatOpts(
                              TcfHeartbeatOpts.getDefault().withPingInterval(DEFAULT_PING_INTERVAL))
                          .withTag(c2r1)
                          .withConnectionCount(10)))
              .build();

      try (TarantoolCrudClient client =
          TarantoolFactory.crud()
              .withReconnectAfter(DEFAULT_RECONNECT_AFTER.toMillis())
              .withConnectionGroups(settings)
              .build()) {

        final TarantoolCrudSpace space = client.space(SPACE);
        awaitUntilTcfIsReady(client, DEFAULT_AWAIT_TIMEOUT);

        final List<Person> tuples = generateTuples(tupleCount, "A");
        List<CompletableFuture<Tuple<Person>>> results = new CopyOnWriteArrayList<>();
        ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();

        final RetryPolicy<Tuple<Person>> retryPolicy =
            RetryPolicy.<Tuple<Person>>builder()
                .handleIf(TcfCrudTest::isToggleTransient)
                .withDelay(Duration.ofMillis(200))
                .withMaxRetries(-1)
                .withMaxDuration(Duration.ofSeconds(30))
                .build();

        final ScheduledExecutorService insertService = Executors.newScheduledThreadPool(4);
        try {
          AtomicInteger id = new AtomicInteger(0);
          insertService.scheduleAtFixedRate(
              () -> {
                if (id.get() < tupleCount) {
                  final int id_f = id.getAndIncrement();
                  results.add(
                      Failsafe.with(retryPolicy)
                          .getStageAsync(
                              () ->
                                  space
                                      .insert(tuples.get(id_f), Person.class)
                                      .whenComplete(
                                          (r, ex) -> {
                                            if (ex != null) {
                                              failures.add(CFUtils.unwrap(ex));
                                            }
                                          })));
                }
              },
              0,
              1,
              TimeUnit.MILLISECONDS);

          TimeUnit.SECONDS.sleep(1);
          toggle(tcf, C1HttpPort);

          Awaitility.await()
              .atMost(DEFAULT_AWAIT_TIMEOUT)
              .pollInterval(DEFAULT_POLL_INTERVAL)
              .until(
                  () ->
                      results.size() == tupleCount
                          && results.stream().allMatch(CompletableFuture::isDone));
          CompletableFuture.allOf(results.toArray(new CompletableFuture[] {})).join();
        } finally {
          insertService.shutdownNow();
        }

        final List<Person> returned =
            results.stream()
                .map(CompletableFuture::join)
                .map(Tuple::get)
                .collect(Collectors.toList());
        Assertions.assertEquals(tuples, returned);

        Awaitility.await()
            .atMost(DEFAULT_AWAIT_TIMEOUT)
            .pollInterval(DEFAULT_POLL_INTERVAL)
            .untilAsserted(() -> Assertions.assertEquals(tupleCount, space.len().join()));

        if (!failures.isEmpty()) {
          Assertions.assertTrue(
              failures.stream()
                  .noneMatch(
                      t ->
                          t instanceof BoxError
                              && ((BoxError) t).errorCode()
                                  == IProtoConstant.IPROTO_ERR_TUPLE_FOUND),
              "duplicate key (IPROTO_ERR_TUPLE_FOUND) detected among errors");
        }
      }
    }
  }

  private static void awaitUntilTcfIsReady(TarantoolCrudClient client, Duration duration) {
    TarantoolCrudSpace space = client.space(SPACE);
    Awaitility.await()
        .atMost(duration)
        .pollInterval(DEFAULT_POLL_INTERVAL)
        .ignoreExceptions()
        .untilAsserted(() -> Assertions.assertEquals(0, space.len().join()));
  }

  private static void awaitUntilTcfIsBroke(TarantoolCrudClient client, Duration duration) {
    TarantoolCrudSpace space = client.space(SPACE);
    Awaitility.await()
        .atMost(duration)
        .pollInterval(DEFAULT_POLL_INTERVAL)
        .untilAsserted(
            () ->
                Assertions.assertThrows(
                    ExecutionException.class, () -> space.len().get(500, TimeUnit.MILLISECONDS)));
  }

  private static List<Person> generateTuples(int count, String name) {
    return IntStream.range(0, count)
        .mapToObj(id -> new Person(id, false, name))
        .collect(Collectors.toList());
  }

  private static void stopNode(String nodeName, GenericContainer<?> c)
      throws IOException, InterruptedException {
    c.execInContainer("/bin/sh", "-c", String.format("tt stop -f %s", nodeName));
  }

  private static void startNode(String nodeName, GenericContainer<?> c)
      throws IOException, InterruptedException {
    c.execInContainer("/bin/sh", "-c", String.format("tt start %s", nodeName));
  }

  private static void killNode(String nodeName, GenericContainer<?> c)
      throws IOException, InterruptedException {
    c.execInContainer("/bin/sh", "-c", String.format("tt kill -f %s", nodeName));
  }

  /**
   * POST /tcf/toggle on the cluster's HTTP endpoint (port from the testcontainers mapping). No
   * auth.
   */
  private static void toggle(GenericContainer<?> c, int containerHttpPort) throws IOException {
    URL url =
        new URL(
            String.format(
                "http://%s:%d/tcf/toggle", c.getHost(), c.getMappedPort(containerHttpPort)));
    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
    try {
      conn.setRequestMethod("POST");
      conn.setConnectTimeout(5_000);
      conn.setReadTimeout(10_000);
      conn.setDoOutput(true);
      conn.getOutputStream().close();
      int code = conn.getResponseCode();
      if (code < 200 || code >= 300) {
        throw new IOException("POST /tcf/toggle failed: HTTP " + code);
      }
    } finally {
      conn.disconnect();
    }
  }

  /** GET /tcf/is_active: true if the cluster is active (HTTP 200), false otherwise (HTTP 418). */
  private static boolean isActive(GenericContainer<?> c, int containerHttpPort) throws IOException {
    URL url =
        new URL(
            String.format(
                "http://%s:%d/tcf/is_active", c.getHost(), c.getMappedPort(containerHttpPort)));
    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
    try {
      conn.setRequestMethod("GET");
      conn.setConnectTimeout(5_000);
      conn.setReadTimeout(5_000);
      return conn.getResponseCode() == HttpURLConnection.HTTP_OK;
    } finally {
      conn.disconnect();
    }
  }

  private static boolean isTransientException(Throwable err) {
    final Throwable e = CFUtils.unwrap(err);

    if (e instanceof IllegalStateException || e instanceof ConnectionClosedException) {
      String m = e.getMessage();
      return "Connection closed by server".equals(m) || "Connection is not established".equals(m);
    }

    if (e instanceof ConnectionException
        && e.getMessage() != null
        && e.getMessage().contains("Failed to send IProto message")) {
      return true;
    }
    return e instanceof NoAvailableClientsException;
  }

  /**
   * Extended set of transient failures for tests that toggle clusters: in addition to connection
   * errors and NoAvailableClientsException, retries responses from a node that has already become
   * passive on the server but is not yet invalidated in the pool (heartbeat lags behind) — "DML is
   * blocked" (code 511) and AccessDenied (code 42), see TcfRunningState#isDmlBlocked. Matched by
   * BoxError code, not by message text.
   */
  private static boolean isToggleTransient(Throwable err) {
    if (isTransientException(err)) {
      return true;
    }
    Throwable e = CFUtils.unwrap(err);
    if (e instanceof BoxError) {
      int code = ((BoxError) e).errorCode();
      return code == TCF_DML_BLOCKED_ERROR_CODE || code == ACCESS_DENIED_ERROR_CODE;
    }

    if (e instanceof TarantoolSlashErrorsException) {
      String msg = e.getMessage();
      return msg != null && (msg.contains("\"code\":42") || msg.contains("\"code\":511"));
    }
    return false;
  }
}
