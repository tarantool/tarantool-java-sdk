/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.integration;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.MeterRegistry;
import io.netty.util.HashedWheelTimer;
import io.netty.util.Timer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.mockito.verification.VerificationAfterDelay;
import org.mockito.verification.VerificationWithTimeout;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.tarantool.TarantoolContainer;
import org.testcontainers.containers.utils.TarantoolContainerClientHelper;
import org.testcontainers.shaded.org.awaitility.Awaitility;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.ManagedResource;
import io.tarantool.core.connection.ConnectionFactory;
import io.tarantool.pool.IProtoClientPool;
import io.tarantool.pool.IProtoClientPoolImpl;
import io.tarantool.pool.InstanceConnectionGroup;
import io.tarantool.pool.PoolEventListener;
import io.tarantool.pool.support.ScriptedPolicy;

/**
 * The lifecycle of a pool entry as it is seen through the pool: connect, failure, reconnect and
 * close in every phase. The pool has no heartbeat, so the entries use the noop availability policy
 * unless a test sets its own policy. The events of the entries are checked on a mock of {@link
 * PoolEventListener}, the waits are done by Awaitility and by the timeouts of the verifications.
 *
 * <p>Two kinds of nodes are used:
 *
 * <ul>
 *   <li>the proxy node lives for the whole class. The proxy of the node loses the requests of the
 *       clients after {@code lock_pipe(true)}, so the node looks like a hung one. The server
 *       connections of the pool can be dropped by the server without restarting the node;
 *   <li>the fixed node is started and stopped by the tests, it always listens to the same port, so
 *       the pool can find it again after the restart.
 * </ul>
 *
 * <p>The connections of the pool are lazy: an entry connects when {@code pool.get} is called for
 * it. The tests share the node and the pipe lock, so they must not run concurrently.
 */
@Timeout(value = 180)
@TestInstance(Lifecycle.PER_METHOD)
@Execution(ExecutionMode.SAME_THREAD)
public class PoolEntryLifecycleTest extends BasePoolTest {

  private static final String TAG = "node-a";

  private static final int PROXY_PORT = 3305;
  private static final int FIXED_PORT = 3311;

  private static final int SIZE = 3;
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
  private static final Duration RECONNECT_AFTER = Duration.ofMillis(500);

  /** The connect timeout that is never reached by the tests: the node is hung for good. */
  private static final Duration HUNG_CONNECT_TIMEOUT = Duration.ofSeconds(30);

  /** The connect timeout of the tests that connect to a live node. */
  private static final Duration POLICY_CONNECT_TIMEOUT = Duration.ofSeconds(5);

  /** The time to wait for an event that must happen. */
  private static final Duration EVENT_TIMEOUT = Duration.ofSeconds(30);

  /** The time to wait for a quick local action. */
  private static final Duration SHORT_TIMEOUT = Duration.ofSeconds(10);

  /** The time the close of a pool must fit in. */
  private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(15);

  /** The time to wait for the threads of an executor. */
  private static final Duration EXECUTOR_TIMEOUT = Duration.ofSeconds(30);

  /** The time to wait for a single attempt to get a client. */
  private static final Duration POLL_GET_TIMEOUT = Duration.ofSeconds(2);

  private static final Duration POLL_INTERVAL = Duration.ofMillis(100);

  /** The time to watch that an event must not happen. */
  private static final Duration QUIET_PERIOD = RECONNECT_AFTER.multipliedBy(3);

  /** The time a connect to a hung node may take at most. */
  private static final Duration MAX_FAILED_CONNECT = Duration.ofSeconds(8);

  /** Drops all the connections that go through the proxy of the node: the node stays alive. */
  private static final String DROP_PROXY_CONNECTIONS = "return drop_proxy_connections()";

  private static final String USER = "pool_user";

  private static TarantoolContainer<?> proxyNode;
  private static String proxyHost;
  private static int proxyPort;

  private TarantoolContainer<?> fixedNode;
  private final List<IProtoClientPool> pools = new ArrayList<>();

  @BeforeAll
  static void beforeAll() {
    proxyNode =
        TarantoolContainerClientHelper.createTarantoolContainer(PROXY_PORT).withEnv(ENV_MAP);
    proxyNode.start();
    TarantoolContainerClientHelper.execInitScript(proxyNode);
    proxyHost = proxyNode.getHost();
    proxyPort = proxyNode.getMappedPort(PROXY_PORT);
  }

  @AfterAll
  static void afterAll() {
    proxyNode.stop();
  }

  @BeforeEach
  void setUp() {
    execLua(proxyNode, "lock_pipe(false)");
  }

  @AfterEach
  void tearDown() {
    execLua(proxyNode, "lock_pipe(false)");
    execLua(proxyNode, "box.schema.user.drop('" + USER + "', {if_exists = true}); return true");
    for (IProtoClientPool pool : pools) {
      try {
        pool.close();
      } catch (Exception ignored) {
        // the test may have closed the pool already
      }
    }
    pools.clear();
    stopFixedNode();
  }

  /**
   * The node is down when the pool is created. The first connect fails, the entry schedules the
   * reconnects by itself and connects when the node appears, without any new request of the user.
   */
  @Test
  void testFirstConnectFailsThenNodeStarts() throws Exception {
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    MeterRegistry registry = createMetricsRegistry();
    IProtoClientPool pool = newPool(listener, registry, true, CONNECT_TIMEOUT);
    pool.setGroups(Collections.singletonList(group(fixedHost(), FIXED_PORT, 1, null, null)));

    CompletableFuture<IProtoClient> first = pool.get(TAG, 0);
    Assertions.assertNotNull(first);
    assertFailed(first);

    Mockito.verify(listener, within(EVENT_TIMEOUT).atLeastOnce())
        .onConnectionFailed(
            ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(0), ArgumentMatchers.any());
    Mockito.verify(listener, within(EVENT_TIMEOUT).atLeastOnce())
        .onReconnectScheduled(
            ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(0), ArgumentMatchers.anyLong());
    Awaitility.await()
        .atMost(SHORT_TIMEOUT)
        .untilAsserted(
            () -> Assertions.assertTrue(registry.get("pool.reconnecting").gauge().value() > 0));

    startFixedNode();
    IProtoClient client = awaitClient(pool, 0);
    Assertions.assertTrue(pingClients(Collections.singletonList(client)));

    Mockito.verify(listener, within(EVENT_TIMEOUT).times(1)).onConnectionOpened(TAG, 0);
    awaitNotReconnecting(registry);
    Assertions.assertTrue(registry.get("pool.connect.errors").counter().count() > 0);
    Assertions.assertEquals(1, registry.get("pool.connect.success").counter().count());
  }

  /**
   * The server drops the connections of the pool, the node stays alive. Every entry reconnects by
   * itself, the clients of the user stay the same objects and keep working.
   */
  @Test
  void testServerDropsConnectionsWithoutRestart() throws Exception {
    int baseline = getActiveConnectionsCount(proxyNode);
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    MeterRegistry registry = createMetricsRegistry();
    IProtoClientPool pool = newPool(listener, registry, true, CONNECT_TIMEOUT);
    pool.setGroups(Collections.singletonList(group(proxyHost, proxyPort, SIZE, null, null)));

    List<IProtoClient> clients = getConnects(pool, TAG, SIZE);
    Assertions.assertTrue(pingClients(clients));
    Assertions.assertEquals(SIZE, getActiveConnectionsCountDelta(proxyNode, baseline));
    Mockito.verify(listener, Mockito.times(SIZE))
        .onConnectionOpened(ArgumentMatchers.eq(TAG), ArgumentMatchers.anyInt());

    dropProxyConnections(SIZE);

    List<IProtoClient> restored = new ArrayList<>();
    for (int i = 0; i < SIZE; i++) {
      Mockito.verify(listener, within(EVENT_TIMEOUT).atLeastOnce())
          .onReconnectScheduled(
              ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(i), ArgumentMatchers.anyLong());
      restored.add(awaitClient(pool, i));
      Assertions.assertSame(clients.get(i), restored.get(i), "the client of the entry " + i);
    }
    Assertions.assertTrue(pingClients(restored));
    Mockito.verify(listener, within(EVENT_TIMEOUT).times(2 * SIZE))
        .onConnectionOpened(ArgumentMatchers.eq(TAG), ArgumentMatchers.anyInt());
    Assertions.assertEquals(SIZE, getActiveConnectionsCountDelta(proxyNode, baseline));
    awaitNotReconnecting(registry);
  }

  /**
   * A graceful shutdown of the node (the node sends the shutdown event before it closes the
   * connections) is handled as a lost connection: the entry reconnects when the node is back.
   */
  @Test
  void testNodeRestartWithGracefulShutdown() {
    checkNodeRestart(true);
  }

  /** The same as {@link #testNodeRestartWithGracefulShutdown()}, but the pool ignores the event. */
  @Test
  void testNodeRestartWithoutGracefulShutdown() {
    checkNodeRestart(false);
  }

  private void checkNodeRestart(boolean gracefulShutdown) {
    startFixedNode();
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    MeterRegistry registry = createMetricsRegistry();
    IProtoClientPool pool = newPool(listener, registry, gracefulShutdown, CONNECT_TIMEOUT);
    pool.setGroups(
        Collections.singletonList(group(fixedNode.getHost(), FIXED_PORT, 1, null, null)));

    IProtoClient client = awaitClient(pool, 0);
    Assertions.assertTrue(pingClients(Collections.singletonList(client)));

    stopFixedNode();
    Mockito.verify(listener, within(EVENT_TIMEOUT).atLeastOnce())
        .onReconnectScheduled(
            ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(0), ArgumentMatchers.anyLong());

    startFixedNode();
    IProtoClient restored = awaitClient(pool, 0);
    Assertions.assertSame(client, restored);
    Assertions.assertTrue(pingClients(Collections.singletonList(restored)));
    Mockito.verify(listener, within(EVENT_TIMEOUT).times(2)).onConnectionOpened(TAG, 0);
    awaitNotReconnecting(registry);
  }

  /**
   * The node accepts the connection but never answers. The connect fails by the timeout, the next
   * attempt is made after {@code reconnectAfter}, and the entry connects when the node is back.
   */
  @Test
  void testConnectToHungNodeFailsAndRetries() throws Exception {
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    MeterRegistry registry = createMetricsRegistry();
    IProtoClientPool pool = newPool(listener, registry, true, CONNECT_TIMEOUT);
    execLua(proxyNode, "lock_pipe(true)");
    pool.setGroups(Collections.singletonList(group(proxyHost, proxyPort, 1, null, null)));

    long start = System.nanoTime();
    CompletableFuture<IProtoClient> first = pool.get(TAG, 0);
    Assertions.assertNotNull(first);
    assertFailed(first);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
    Assertions.assertTrue(
        elapsed.compareTo(CONNECT_TIMEOUT.multipliedBy(8).dividedBy(10)) >= 0,
        "failed too early: " + elapsed);
    Assertions.assertTrue(elapsed.compareTo(MAX_FAILED_CONNECT) < 0, "failed too late: " + elapsed);

    Mockito.verify(listener, within(EVENT_TIMEOUT).atLeast(2))
        .onConnectionFailed(
            ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(0), ArgumentMatchers.any());
    ArgumentCaptor<Long> delays = ArgumentCaptor.forClass(Long.class);
    Mockito.verify(listener, Mockito.atLeastOnce())
        .onReconnectScheduled(ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(0), delays.capture());
    for (long delay : delays.getAllValues()) {
      Assertions.assertEquals(RECONNECT_AFTER, Duration.ofMillis(delay));
    }
    Assertions.assertTrue(registry.get("pool.connect.errors").counter().count() >= 2);

    execLua(proxyNode, "lock_pipe(false)");
    IProtoClient client = awaitClient(pool, 0);
    Assertions.assertTrue(pingClients(Collections.singletonList(client)));
  }

  /**
   * The password is wrong: the entry keeps trying. After the password is fixed on the server, the
   * entry connects without any action of the user.
   */
  @Test
  void testBadCredentialsRecoverAfterPasswordFix() throws Exception {
    execLua(
        proxyNode,
        "box.schema.user.create('"
            + USER
            + "', {password = 'right', if_not_exists = true});"
            + " box.schema.user.passwd('"
            + USER
            + "', 'right'); return true");
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    IProtoClientPool pool = newPool(listener, createMetricsRegistry(), true, CONNECT_TIMEOUT);
    pool.setGroups(Collections.singletonList(group(proxyHost, proxyPort, 1, USER, "wrong")));

    assertFailed(pool.get(TAG, 0));
    Mockito.verify(listener, within(EVENT_TIMEOUT).atLeast(2))
        .onConnectionFailed(
            ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(0), ArgumentMatchers.any());
    Mockito.verify(listener, Mockito.never()).onConnectionOpened(TAG, 0);

    execLua(proxyNode, "box.schema.user.passwd('" + USER + "', 'wrong'); return true");

    IProtoClient client = awaitClient(pool, 0);
    Assertions.assertTrue(client.isConnected());
    Mockito.verify(listener, within(EVENT_TIMEOUT).times(1)).onConnectionOpened(TAG, 0);
  }

  /**
   * The pool is closed while the entry is connecting (the node does not answer). The close does not
   * hang, the pending future fails and the entry does not connect after the node is back.
   */
  @Test
  void testCloseWhileConnecting() throws Exception {
    int baseline = getActiveConnectionsCount(proxyNode);
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    MeterRegistry registry = createMetricsRegistry();
    try (IProtoClientPool pool = newPool(listener, registry, true, HUNG_CONNECT_TIMEOUT)) {
      execLua(proxyNode, "lock_pipe(true)");
      pool.setGroups(Collections.singletonList(group(proxyHost, proxyPort, 1, null, null)));

      CompletableFuture<IProtoClient> pending = pool.get(TAG, 0);
      Assertions.assertNotNull(pending);
      Assertions.assertFalse(pending.isDone(), "the node is hung: the connect must be in progress");

      Assertions.assertTimeoutPreemptively(CLOSE_TIMEOUT, pool::close);
      assertFailed(pending);

      execLua(proxyNode, "lock_pipe(false)");
      Mockito.verify(listener, quietFor(QUIET_PERIOD).never())
          .onConnectionOpened(ArgumentMatchers.any(), ArgumentMatchers.anyInt());
      Assertions.assertEquals(0, getActiveConnectionsCountDelta(proxyNode, baseline));
      Assertions.assertEquals(0, registry.get("pool.reconnecting").gauge().value());
    }
  }

  /**
   * The pool is closed while the entry waits for the next reconnect. The reconnect is canceled: the
   * entry does not connect when the node appears.
   */
  @Test
  void testCloseWhileWaitingForReconnect() throws Exception {
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    MeterRegistry registry = createMetricsRegistry();
    IProtoClientPool pool = newPool(listener, registry, true, CONNECT_TIMEOUT);
    pool.setGroups(Collections.singletonList(group(fixedHost(), FIXED_PORT, 1, null, null)));

    assertFailed(pool.get(TAG, 0));
    Mockito.verify(listener, within(EVENT_TIMEOUT).atLeastOnce())
        .onReconnectScheduled(
            ArgumentMatchers.eq(TAG), ArgumentMatchers.eq(0), ArgumentMatchers.anyLong());

    pool.close();
    Assertions.assertEquals(0, registry.get("pool.reconnecting").gauge().value());

    startFixedNode();
    Mockito.verify(listener, quietFor(QUIET_PERIOD).never())
        .onConnectionOpened(ArgumentMatchers.any(), ArgumentMatchers.anyInt());
    Assertions.assertEquals(0, getActiveConnectionsCount(fixedNode));
  }

  /**
   * The pool is closed while the availability policy is starting (its start never completes). The
   * policy is stopped exactly once and the connection is closed.
   */
  @Test
  void testCloseWhilePolicyIsStarting() throws Exception {
    int baseline = getActiveConnectionsCount(proxyNode);
    ScriptedPolicy policy = new ScriptedPolicy().nextStartReturns(new CompletableFuture<>());
    try (IProtoClientPool pool =
        newPool(
            Mockito.mock(PoolEventListener.class),
            createMetricsRegistry(),
            true,
            POLICY_CONNECT_TIMEOUT)) {
      InstanceConnectionGroup group =
          InstanceConnectionGroup.builder()
              .withHost(proxyHost)
              .withPort(proxyPort)
              .withSize(1)
              .withTag(TAG)
              .withAvailabilityPolicy(policy)
              .build();
      pool.setGroups(Collections.singletonList(group));

      // the connect future does not wait for the policy
      CompletableFuture<IProtoClient> connected = pool.get(TAG, 0);
      Assertions.assertNotNull(connected);
      getWithin(connected, SHORT_TIMEOUT);
      Awaitility.await().atMost(SHORT_TIMEOUT).until(() -> policy.startCalls() == 1);

      Assertions.assertTimeoutPreemptively(CLOSE_TIMEOUT, pool::close);

      Assertions.assertEquals(Arrays.asList("start", "stop"), policy.calls());
      Awaitility.await()
          .atMost(SHORT_TIMEOUT)
          .untilAsserted(
              () ->
                  Assertions.assertEquals(0, getActiveConnectionsCountDelta(proxyNode, baseline)));
    }
  }

  /**
   * The pool is closed twice and from several threads at once. Every call completes, and every
   * entry (the connected one and the entries that never connected) reports the close once.
   */
  @Test
  void testCloseIsIdempotentAndThreadSafe() throws Exception {
    int baseline = getActiveConnectionsCount(proxyNode);
    PoolEventListener listener = Mockito.mock(PoolEventListener.class);
    IProtoClientPool pool = newPool(listener, createMetricsRegistry(), true, CONNECT_TIMEOUT);
    pool.setGroups(Collections.singletonList(group(proxyHost, proxyPort, SIZE, null, null)));
    // only the first entry connects: the entries are lazy
    getWithin(pool.get(TAG, 0), SHORT_TIMEOUT);

    int threads = 4;
    ExecutorService executor = Executors.newFixedThreadPool(threads);
    try {
      CyclicBarrier barrier = new CyclicBarrier(threads);
      List<Future<?>> closes = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        closes.add(
            executor.submit(
                () -> {
                  awaitBarrier(barrier);
                  pool.close();
                  return null;
                }));
      }
      for (Future<?> close : closes) {
        getWithin(close, EXECUTOR_TIMEOUT);
      }
    } finally {
      executor.shutdownNow();
    }
    pool.close();

    for (int i = 0; i < SIZE; i++) {
      Mockito.verify(listener, Mockito.times(1)).onConnectionClosed(TAG, i);
    }
    Assertions.assertEquals(0, getActiveConnectionsCountDelta(proxyNode, baseline));
  }

  /*
   **********************************************************
   * Concurrency and the client of the entry
   **********************************************************
   */

  /**
   * Many threads ask for the same connecting entry at once. Everybody gets the same client, and
   * only one connection is made.
   */
  @Test
  void testConcurrentGetsShareOneConnection() throws Exception {
    int baseline = getActiveConnectionsCount(proxyNode);
    MeterRegistry registry = createMetricsRegistry();
    try (IProtoClientPool pool =
        newPool(Mockito.mock(PoolEventListener.class), registry, true, CONNECT_TIMEOUT)) {
      pool.setGroups(Collections.singletonList(group(proxyHost, proxyPort, 1, null, null)));

      int threads = 32;
      ExecutorService executor = Executors.newFixedThreadPool(threads);
      try {
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<CompletableFuture<IProtoClient>>> gets = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
          gets.add(
              executor.submit(
                  () -> {
                    awaitBarrier(barrier);
                    return pool.get(TAG, 0);
                  }));
        }
        IProtoClient first = null;
        for (Future<CompletableFuture<IProtoClient>> get : gets) {
          CompletableFuture<IProtoClient> future = getWithin(get, EXECUTOR_TIMEOUT);
          Assertions.assertNotNull(future);
          IProtoClient client = getWithin(future, SHORT_TIMEOUT);
          if (first == null) {
            first = client;
          }
          Assertions.assertSame(first, client);
        }
      } finally {
        executor.shutdownNow();
      }
      Assertions.assertEquals(1, getActiveConnectionsCountDelta(proxyNode, baseline));
      Assertions.assertEquals(1, registry.get("pool.connect.success").counter().count());
    }
  }

  /**
   * A request is in flight when the server drops the connection. The request fails instead of
   * hanging, and the same client object serves the requests after the reconnect.
   */
  @Test
  void testInFlightRequestFailsOnDropAndClientSurvives() throws Exception {
    int baseline = getActiveConnectionsCount(proxyNode);
    IProtoClientPool pool =
        newPool(
            Mockito.mock(PoolEventListener.class), createMetricsRegistry(), true, CONNECT_TIMEOUT);
    pool.setGroups(Collections.singletonList(group(proxyHost, proxyPort, 1, null, null)));
    IProtoClient client = awaitClient(pool, 0);
    Assertions.assertTrue(pingClients(Collections.singletonList(client)));

    execLua(proxyNode, "lock_pipe(true)");
    CompletableFuture<?> inFlight = client.ping();
    Assertions.assertFalse(inFlight.isDone(), "the pipe is locked: the request must be in flight");

    dropProxyConnections(1);
    assertFailed(inFlight);

    execLua(proxyNode, "lock_pipe(false)");
    IProtoClient restored = awaitClient(pool, 0);
    Assertions.assertSame(client, restored);
    Assertions.assertTrue(pingClients(Collections.singletonList(restored)));
    Assertions.assertEquals(1, getActiveConnectionsCountDelta(proxyNode, baseline));
  }

  /*
   **********************************************************
   * Helpers
   **********************************************************
   */

  private IProtoClientPool newPool(
      PoolEventListener listener,
      MeterRegistry registry,
      boolean gracefulShutdown,
      Duration connectTimeout) {
    ManagedResource<Timer> timerResource =
        ManagedResource.owned(new HashedWheelTimer(), Timer::stop);
    ConnectionFactory factory = new ConnectionFactory(bootstrap, timerResource.get());
    IProtoClientPoolImpl pool =
        new IProtoClientPoolImpl(
            factory, timerResource, gracefulShutdown, null, null, registry, null, false, listener);
    // the entries read the timings when they are created: set them before the groups
    pool.setConnectTimeout(connectTimeout.toMillis());
    pool.setReconnectAfter(RECONNECT_AFTER.toMillis());
    this.pools.add(pool);
    return pool;
  }

  private static InstanceConnectionGroup group(
      String host, int port, int size, String user, String password) {
    InstanceConnectionGroup.Builder builder =
        InstanceConnectionGroup.builder().withHost(host).withPort(port).withSize(size).withTag(TAG);
    if (user != null) {
      builder.withUser(user).withPassword(password);
    }
    return builder.build();
  }

  /** The host of the fixed node: it is known even when the node is not started. */
  private static String fixedHost() {
    return DockerClientFactory.instance().dockerHostIpAddress();
  }

  private void startFixedNode() {
    this.fixedNode =
        TarantoolContainerClientHelper.createTarantoolContainer()
            .withEnv(ENV_MAP)
            .withFixedExposedPort(FIXED_PORT, 3301);
    this.fixedNode.start();
    TarantoolContainerClientHelper.execInitScript(this.fixedNode);
  }

  private void stopFixedNode() {
    if (this.fixedNode != null) {
      this.fixedNode.stop();
      this.fixedNode = null;
    }
  }

  /** Asks the pool for the entry until the entry is available and connected. */
  private IProtoClient awaitClient(IProtoClientPool pool, int index) {
    AtomicReference<IProtoClient> client = new AtomicReference<>();
    Awaitility.await()
        .atMost(EVENT_TIMEOUT)
        .pollInterval(POLL_INTERVAL)
        .ignoreExceptions()
        .until(
            () -> {
              CompletableFuture<IProtoClient> future = pool.get(TAG, index);
              if (future == null) {
                return false;
              }
              client.set(getWithin(future, POLL_GET_TIMEOUT));
              return true;
            });
    return client.get();
  }

  private static void awaitNotReconnecting(MeterRegistry registry) {
    Awaitility.await()
        .atMost(SHORT_TIMEOUT)
        .untilAsserted(
            () -> Assertions.assertEquals(0, registry.get("pool.reconnecting").gauge().value()));
  }

  /**
   * Closes the connections of the pool on the proxy side, the node itself stays alive. Only the
   * connections of the pool go through the proxy, so their count is known.
   */
  private void dropProxyConnections(int expected) throws Exception {
    List<?> result =
        TarantoolContainerClientHelper.executeCommandDecoded(proxyNode, DROP_PROXY_CONNECTIONS);
    Assertions.assertEquals(expected, ((Number) result.get(0)).intValue());
  }

  /** The future must complete exceptionally in time: neither succeed nor hang. */
  private static void assertFailed(CompletableFuture<?> future) throws Exception {
    try {
      getWithin(future, SHORT_TIMEOUT);
      Assertions.fail("The future is completed successfully");
    } catch (ExecutionException | CancellationException expected) {
      // expected
    } catch (TimeoutException e) {
      Assertions.fail("The future is still pending", e);
    }
  }

  /** The only place that converts the timeout of a blocking wait: the JDK 8 API takes a unit. */
  private static <T> T getWithin(Future<T> future, Duration timeout) throws Exception {
    return future.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
  }

  private static void awaitBarrier(CyclicBarrier barrier) throws Exception {
    barrier.await(SHORT_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS);
  }

  /** The mockito verification that waits for the call at most the given time. */
  private static VerificationWithTimeout within(Duration timeout) {
    return Mockito.timeout(timeout.toMillis());
  }

  /** The mockito verification that checks the calls after the given time has passed. */
  private static VerificationAfterDelay quietFor(Duration period) {
    return Mockito.after(period.toMillis());
  }
}
