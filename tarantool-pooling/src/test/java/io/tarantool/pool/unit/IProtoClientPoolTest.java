/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.unit;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.ChannelOption;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.util.HashedWheelTimer;
import io.netty.util.Timer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.ManagedResource;
import io.tarantool.core.connection.ConnectionFactory;
import io.tarantool.pool.IProtoClientPool;
import io.tarantool.pool.IProtoClientPoolImpl;
import io.tarantool.pool.InstanceConnectionGroup;
import io.tarantool.pool.PoolEntryView;
import io.tarantool.pool.PoolEventListener;
import io.tarantool.pool.exceptions.PoolClosedException;
import io.tarantool.pool.support.ScriptedPolicy;

@TestInstance(Lifecycle.PER_METHOD)
@Execution(ExecutionMode.CONCURRENT)
public class IProtoClientPoolTest {

  /** The node that does not exist: the connection to it is refused at once. */
  private static final String UNREACHABLE_HOST = "127.0.0.1";

  private static final int UNREACHABLE_PORT = 1;
  private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(10);
  private static final Duration POLL_INTERVAL = Duration.ofMillis(20);

  protected static final Bootstrap bootstrap =
      new Bootstrap()
          .group(new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory()))
          .channel(NioSocketChannel.class)
          .option(ChannelOption.SO_REUSEADDR, true)
          .option(ChannelOption.SO_KEEPALIVE, true)
          .option(ChannelOption.TCP_NODELAY, true)
          .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 3000);

  protected ConnectionFactory factory;
  protected IProtoClientPool pool;

  @BeforeEach
  public void setUp() {
    ManagedResource<Timer> timerResource =
        ManagedResource.owned(new HashedWheelTimer(), Timer::stop);
    factory = new ConnectionFactory(bootstrap, timerResource.get());
    pool = new IProtoClientPoolImpl(factory, timerResource);
  }

  @AfterEach
  public void tearDown() throws Exception {
    pool.close();
  }

  @Test
  public void testConnectionTimeoutGetterAndSetter() {
    long timeout = 1000;
    pool.setConnectTimeout(timeout);
    Assertions.assertEquals(timeout, pool.getConnectTimeout());
  }

  @Test
  public void testConnectionTimeoutWithInvalidValue() {
    Assertions.assertThrows(IllegalArgumentException.class, () -> pool.setConnectTimeout(-1));
    Assertions.assertThrows(IllegalArgumentException.class, () -> pool.setConnectTimeout(0));
  }

  @Test
  public void testReconnectAfterGetterAndSetter() {
    long reconnectAfter = 2000;
    pool.setReconnectAfter(reconnectAfter);
    Assertions.assertEquals(reconnectAfter, pool.getReconnectAfter());
  }

  @Test
  public void testReconnectAfterWithInvalidValue() {
    Assertions.assertThrows(IllegalArgumentException.class, () -> pool.setReconnectAfter(-1));
    Assertions.assertThrows(IllegalArgumentException.class, () -> pool.setReconnectAfter(0));
  }

  @Test
  public void testHasAvailableClientsInitially() {
    Assertions.assertFalse(pool.hasAvailableClients());
  }

  @Test
  public void testAvailableConnectionsInitially() {
    Assertions.assertEquals(0, pool.availableConnections());
  }

  @Test
  public void testGetTagsWhenNoGroups() {
    List<String> tags = pool.getTags();
    Assertions.assertNotNull(tags);
    Assertions.assertTrue(tags.isEmpty());
  }

  @Test
  public void testGetTagsReturnsCorrectTags() {
    List<InstanceConnectionGroup> groups =
        Arrays.asList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(2)
                .withTag("node-1")
                .build(),
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3302)
                .withSize(3)
                .withTag("node-2")
                .build());

    pool.setGroups(groups);

    List<String> tags = pool.getTags();
    Assertions.assertEquals(2, tags.size());
    Assertions.assertTrue(tags.contains("node-1"));
    Assertions.assertTrue(tags.contains("node-2"));
  }

  @Test
  public void testGetGroupSizeWithNonExistentTag() {
    Assertions.assertThrows(
        NoSuchElementException.class, () -> pool.getGroupSize("non-existent-tag"));
  }

  @Test
  public void testPoolGetWithNonExistentTag() {
    Assertions.assertThrows(NoSuchElementException.class, () -> pool.get("non-existent-tag", 0));
  }

  @Test
  public void testPoolGetWithValidTagButInvalidIndex() {
    List<InstanceConnectionGroup> groups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(2)
                .withTag("node-1")
                .build());

    pool.setGroups(groups);

    // Valid tag, but index out of bounds
    Assertions.assertThrows(IndexOutOfBoundsException.class, () -> pool.get("node-1", 5));
  }

  @Test
  public void testPoolGetWithValidParametersReturnsFuture() {
    List<InstanceConnectionGroup> groups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(1)
                .withTag("node-1")
                .build());

    pool.setGroups(groups);

    CompletableFuture<IProtoClient> future = pool.get("node-1", 0);
    Assertions.assertNotNull(future);
  }

  @Test
  public void testForEachExecutesActionOnAllClients() {
    List<InstanceConnectionGroup> groups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(2)
                .withTag("node-1")
                .build());

    pool.setGroups(groups);

    final int[] counter = {0};
    Consumer<IProtoClient> countingConsumer = client -> counter[0]++;

    pool.forEach(countingConsumer);

    Assertions.assertEquals(2, counter[0]);
  }

  @Test
  public void testGetFactory() {
    Assertions.assertEquals(factory, pool.getFactory());
  }

  @Test
  public void testClosePool() throws Exception {
    List<InstanceConnectionGroup> groups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(2)
                .withTag("node-1")
                .build());

    pool.setGroups(groups);

    // Pool should work before closing
    Assertions.assertEquals(2, pool.getGroupSize("node-1"));

    pool.close();

    // After closing, getting a client should throw PoolClosedException
    Assertions.assertThrows(PoolClosedException.class, () -> pool.get("node-1", 0));
  }

  @Test
  public void testSetGroupsWhenRemovingGroupEntirely() {
    List<InstanceConnectionGroup> initialGroups =
        Arrays.asList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(3)
                .withTag("node-1")
                .build(),
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3302)
                .withSize(2)
                .withTag("node-2")
                .build());

    pool.setGroups(initialGroups);

    Assertions.assertEquals(3, pool.getGroupSize("node-1"));
    Assertions.assertEquals(2, pool.getGroupSize("node-2"));

    // Remove one group entirely
    List<InstanceConnectionGroup> reducedGroups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(3)
                .withTag("node-1")
                .build());

    pool.setGroups(reducedGroups);

    Assertions.assertEquals(3, pool.getGroupSize("node-1"));
    Assertions.assertThrows(NoSuchElementException.class, () -> pool.getGroupSize("node-2"));
  }

  @Test
  public void testSetGroupsWithInvalidIndexAfterResize() {
    List<InstanceConnectionGroup> initialGroups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(3)
                .withTag("node-1")
                .build());

    pool.setGroups(initialGroups);

    List<InstanceConnectionGroup> reducedGroups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(1)
                .withTag("node-1")
                .build());

    pool.setGroups(reducedGroups);

    Assertions.assertEquals(1, pool.getGroupSize("node-1"));

    Assertions.assertThrows(IndexOutOfBoundsException.class, () -> pool.get("node-1", 1));
  }

  @Test
  public void testSetGroupsExpandAndShrinkMultipleTimes() {
    final String tag = "node-1";
    final int port = 3301;
    final String host = "localhost";

    // Test sizes in sequence: start with 2, expand to 5, shrink to 3, shrink to 1
    int[] sizes = {2, 5, 3, 1};

    for (int size : sizes) {
      List<InstanceConnectionGroup> groups =
          Collections.singletonList(
              InstanceConnectionGroup.builder()
                  .withHost(host)
                  .withPort(port)
                  .withSize(size)
                  .withTag(tag)
                  .build());

      pool.setGroups(groups);
      Assertions.assertEquals(size, pool.getGroupSize(tag));
    }
  }

  @Test
  public void testSetGroupsWithEmptyListRemovesAllGroups() {
    List<InstanceConnectionGroup> initialGroups =
        Collections.singletonList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(2)
                .withTag("node-1")
                .build());

    pool.setGroups(initialGroups);
    Assertions.assertEquals(1, pool.getTags().size());

    pool.setGroups(Collections.emptyList());

    Assertions.assertEquals(0, pool.getTags().size());
    Assertions.assertThrows(NoSuchElementException.class, () -> pool.getGroupSize("node-1"));
  }

  @Test
  public void testAvailableConnectionsAfterSettingGroups() {
    List<InstanceConnectionGroup> groups =
        Arrays.asList(
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3301)
                .withSize(3)
                .withTag("node-1")
                .build(),
            InstanceConnectionGroup.builder()
                .withHost("localhost")
                .withPort(3302)
                .withSize(2)
                .withTag("node-2")
                .build());

    pool.setGroups(groups);

    Assertions.assertEquals(5, pool.availableConnections());
    Assertions.assertTrue(pool.hasAvailableClients());
  }

  @Test
  public void testGroupPolicyIsInitializedForEveryEntry() {
    ScriptedPolicy policy = new ScriptedPolicy();

    pool.setGroups(
        Collections.singletonList(
            builder("node-1", "localhost", 3301, 2).withAvailabilityPolicy(policy).build()));

    Assertions.assertEquals(2, policy.initViews().size());
    Assertions.assertEquals(new HashSet<>(Arrays.asList(0, 1)), indexesOf(policy));
    for (PoolEntryView view : policy.initViews()) {
      Assertions.assertEquals("node-1", view.metadata().settings().getTag());
    }
  }

  @Test
  public void testExpandInitializesOnlyNewEntries() {
    ScriptedPolicy policy = new ScriptedPolicy();
    pool.setGroups(
        Collections.singletonList(
            builder("node-1", "localhost", 3301, 2).withAvailabilityPolicy(policy).build()));

    pool.setGroups(
        Collections.singletonList(
            builder("node-1", "localhost", 3301, 4).withAvailabilityPolicy(policy).build()));

    Assertions.assertEquals(4, policy.initViews().size(), "The old entries must be kept");
    Assertions.assertEquals(new HashSet<>(Arrays.asList(0, 1, 2, 3)), indexesOf(policy));
  }

  @Test
  public void testSameGroupKeepsEntries() {
    ScriptedPolicy policy = new ScriptedPolicy();
    pool.setGroups(
        Collections.singletonList(
            builder("node-1", "localhost", 3301, 2).withAvailabilityPolicy(policy).build()));

    pool.setGroups(
        Collections.singletonList(
            builder("node-1", "localhost", 3301, 2).withAvailabilityPolicy(policy).build()));

    Assertions.assertEquals(2, policy.initViews().size(), "An unchanged group must not be rebuilt");
  }

  @Test
  public void testChangedAddressRecreatesEntries() {
    ScriptedPolicy policy = new ScriptedPolicy();
    pool.setGroups(
        Collections.singletonList(
            builder("node-1", "localhost", 3301, 2).withAvailabilityPolicy(policy).build()));
    InstanceConnectionGroup changed =
        builder("node-1", "localhost", 3302, 2).withAvailabilityPolicy(policy).build();

    pool.setGroups(Collections.singletonList(changed));

    Assertions.assertEquals(4, policy.initViews().size(), "The entries must be recreated");
    for (PoolEntryView view : policy.initViews().subList(2, 4)) {
      Assertions.assertEquals(changed.getAddress(), view.metadata().settings().getAddress());
    }
  }

  @Test
  public void testChangedTagReplacesGroup() {
    pool.setGroups(Collections.singletonList(builder("node-1", "localhost", 3301, 2).build()));

    pool.setGroups(Collections.singletonList(builder("node-2", "localhost", 3301, 2).build()));

    Assertions.assertEquals(Collections.singletonList("node-2"), pool.getTags());
    Assertions.assertThrows(NoSuchElementException.class, () -> pool.get("node-1", 0));
    Assertions.assertNotNull(pool.get("node-2", 0));
  }

  @Test
  public void testGetOfLockedEntryReturnsNullAndIsCounted() throws Exception {
    SimpleMeterRegistry registry = newRegistry();
    try (IProtoClientPool registryPool = newPool(registry)) {
      registryPool.setGroups(
          Collections.singletonList(
              builder("node-1", UNREACHABLE_HOST, UNREACHABLE_PORT, 2).build()));
      CompletableFuture<IProtoClient> failing = registryPool.get("node-1", 0);
      awaitFailure(failing);

      Assertions.assertNull(registryPool.get("node-1", 0), "A failed entry must not be handed out");
      Assertions.assertNotNull(
          registryPool.get("node-1", 1), "An entry that has not failed must be");

      Assertions.assertEquals(1.0, registry.get("pool.request.unavail").counter().count());
      waitFor(
          () ->
              Assertions.assertEquals(1.0, registry.get("pool.request.errors").counter().count()));
    }
  }

  @Test
  public void testFailedConnectionsAreNotAvailable() throws Exception {
    SimpleMeterRegistry registry = newRegistry();
    try (IProtoClientPool registryPool = newPool(registry)) {
      registryPool.setGroups(
          Collections.singletonList(
              builder("node-1", UNREACHABLE_HOST, UNREACHABLE_PORT, 2).build()));
      Assertions.assertEquals(2, registryPool.availableConnections());
      Assertions.assertEquals(2.0, registry.get("pool.size").gauge().value());

      awaitFailure(registryPool.get("node-1", 0));
      awaitFailure(registryPool.get("node-1", 1));

      waitFor(
          () -> {
            Assertions.assertEquals(0, registryPool.availableConnections());
            Assertions.assertFalse(registryPool.hasAvailableClients());
            Assertions.assertEquals(2.0, registry.get("pool.size").gauge().value());
            Assertions.assertEquals(0.0, registry.get("pool.available").gauge().value());
            Assertions.assertEquals(2.0, registry.get("pool.unavailable").gauge().value());
            Assertions.assertEquals(2.0, registry.get("pool.reconnecting").gauge().value());
            Assertions.assertEquals(0.0, registry.get("pool.invalidated").gauge().value());
          });
    }
  }

  @Test
  public void testForEachVisitsClientsOfFailedEntries() {
    pool.setGroups(
        Collections.singletonList(
            builder("node-1", UNREACHABLE_HOST, UNREACHABLE_PORT, 2).build()));
    awaitFailure(pool.get("node-1", 0));
    List<IProtoClient> visited = new ArrayList<>();

    Assertions.assertDoesNotThrow(() -> pool.forEach(visited::add));

    Assertions.assertEquals(2, visited.size());
  }

  @Test
  public void testRepeatedCloseIsSafe() throws Exception {
    pool.setGroups(Collections.singletonList(builder("node-1", "localhost", 3301, 2).build()));

    pool.close();

    Assertions.assertDoesNotThrow(() -> pool.close());
  }

  @Test
  public void testSetGroupsAfterCloseFailsWithPoolClosedException() throws Exception {
    pool.close();

    Assertions.assertThrows(
        PoolClosedException.class,
        () ->
            pool.setGroups(
                Collections.singletonList(builder("node-1", "localhost", 3301, 1).build())));
    Assertions.assertTrue(pool.getTags().isEmpty());
  }

  /** The client requires its metrics to be registered before it is created. */
  private static SimpleMeterRegistry newRegistry() {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    LongTaskTimer.builder("request.timer").register(registry);
    Counter.builder("request.counter").register(registry);
    Counter.builder("response.success").register(registry);
    Counter.builder("response.errors").register(registry);
    Counter.builder("response.ignored").register(registry);
    return registry;
  }

  private IProtoClientPool newPool(SimpleMeterRegistry registry) {
    return new IProtoClientPoolImpl(
        factory,
        ManagedResource.owned(new HashedWheelTimer(), Timer::stop),
        true,
        null,
        null,
        registry,
        null,
        null,
        false,
        null);
  }

  private static InstanceConnectionGroup.Builder builder(
      String tag, String host, int port, int size) {
    return InstanceConnectionGroup.builder()
        .withHost(host)
        .withPort(port)
        .withSize(size)
        .withTag(tag);
  }

  private static Set<Integer> indexesOf(ScriptedPolicy policy) {
    return policy.initViews().stream()
        .map(view -> view.metadata().index())
        .collect(Collectors.toSet());
  }

  private static void awaitFailure(CompletableFuture<IProtoClient> future) {
    Assertions.assertThrows(
        ExecutionException.class, () -> future.get(WAIT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS));
  }

  /** Repeats the check until it passes: the counters of the pool are updated asynchronously. */
  private static void waitFor(Runnable check) throws InterruptedException {
    final long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
    while (true) {
      try {
        check.run();
        return;
      } catch (AssertionError e) {
        if (System.nanoTime() > deadline) {
          throw e;
        }
        TimeUnit.NANOSECONDS.sleep(POLL_INTERVAL.toNanos());
      }
    }
  }

  private static void awaitStart(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  @Test
  public void testEagerGroupConnectsWithoutGet() throws Exception {
    final List<String> failedEntries = new CopyOnWriteArrayList<>();
    final PoolEventListener listener =
        new PoolEventListener() {
          @Override
          public void onConnectionFailed(String tag, int index, Throwable throwable) {
            failedEntries.add(tag + "/" + index);
          }
        };

    try (IProtoClientPool eagerPool =
        new IProtoClientPoolImpl(
            factory,
            ManagedResource.owned(new HashedWheelTimer(), Timer::stop),
            true,
            null,
            null,
            null,
            null,
            null,
            false,
            listener)) {
      eagerPool.setGroups(
          Arrays.asList(
              builder("eager", UNREACHABLE_HOST, UNREACHABLE_PORT, 2).eager().build(),
              builder("lazy", UNREACHABLE_HOST, UNREACHABLE_PORT, 2).build()));

      waitFor(
          () ->
              Assertions.assertTrue(
                  failedEntries.containsAll(Arrays.asList("eager/0", "eager/1")),
                  "The eager group must connect without get()"));
      Assertions.assertTrue(
          failedEntries.stream().noneMatch(entry -> entry.startsWith("lazy/")),
          "The lazy group must not connect until get()");
    }
  }
}
