/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client;

import java.util.function.Function;

import io.netty.util.Timer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import io.tarantool.balancer.BalancerMode;
import io.tarantool.balancer.TarantoolBalancer;
import io.tarantool.balancer.TarantoolBalancerCtx;
import io.tarantool.balancer.TarantoolDistributingRoundRobinBalancer;
import io.tarantool.client.factory.TarantoolBoxClientBuilder;
import io.tarantool.client.factory.TarantoolFactory;
import io.tarantool.pool.IProtoClientPool;

/**
 * The tests of the balancer factory API of the client builder.
 *
 * <p>Only the public API is checked here: what the builder accepts and what it reports back. The
 * balancer itself is created by the client, so it is covered by the integration tests.
 */
@Timeout(value = 5)
@Execution(ExecutionMode.CONCURRENT)
@TestInstance(Lifecycle.PER_METHOD)
public class BalancerFactoryTest {

  @Test
  void testDefaultFactory() {
    final TarantoolBoxClientBuilder builder = TarantoolFactory.box();

    Assertions.assertSame(TarantoolBalancer.DEFAULT_BALANCER_FACTORY, builder.balancerFactory());
    Assertions.assertNull(builder.getBalancerClass());
  }

  @Test
  void testWithBalancer() {
    final Function<TarantoolBalancerCtx, TarantoolBalancer> factory = ctx -> null;
    final TarantoolBoxClientBuilder builder = TarantoolFactory.box().withBalancer(factory);

    Assertions.assertSame(factory, builder.balancerFactory());
    Assertions.assertNull(builder.getBalancerClass());
  }

  @Test
  void testWithBalancerClass() {
    final TarantoolBoxClientBuilder builder =
        TarantoolFactory.box().withBalancerClass(TarantoolDistributingRoundRobinBalancer.class);

    Assertions.assertEquals(
        TarantoolDistributingRoundRobinBalancer.class, builder.getBalancerClass());
    Assertions.assertNotNull(builder.balancerFactory());
  }

  @Test
  void testLastCallWins() {
    final TarantoolBoxClientBuilder afterFactory =
        TarantoolFactory.box()
            .withBalancerClass(TarantoolDistributingRoundRobinBalancer.class)
            .withBalancer(ctx -> null);
    Assertions.assertNull(afterFactory.getBalancerClass());

    final TarantoolBoxClientBuilder afterClass =
        TarantoolFactory.box()
            .withBalancer(ctx -> null)
            .withBalancerClass(TarantoolDistributingRoundRobinBalancer.class);
    Assertions.assertEquals(
        TarantoolDistributingRoundRobinBalancer.class, afterClass.getBalancerClass());
  }

  @Test
  void testWithBalancerNull() {
    Assertions.assertThrows(
        NullPointerException.class, () -> TarantoolFactory.box().withBalancer(null));
  }

  @Test
  void testWithBalancerClassNull() {
    Assertions.assertThrows(
        IllegalArgumentException.class, () -> TarantoolFactory.box().withBalancerClass(null));
  }

  @Test
  void testFactoryOfNull() {
    Assertions.assertThrows(NullPointerException.class, () -> TarantoolBalancer.factoryOf(null));
  }

  @Test
  void testFactoryOfClassWithoutConstructor() {
    // the interface has no constructor at all, so the lookup always fails
    final Function<TarantoolBalancerCtx, TarantoolBalancer> factory =
        TarantoolBalancer.factoryOf(TarantoolBalancer.class);

    final IllegalArgumentException exception =
        Assertions.assertThrows(IllegalArgumentException.class, () -> factory.apply(emptyCtx()));
    Assertions.assertNotNull(exception.getCause());
  }

  @Test
  void testModeFactory() {
    final Function<TarantoolBalancerCtx, TarantoolBalancer> factory =
        BalancerMode.DISTRIBUTING_ROUND_ROBIN.toFactory();

    Assertions.assertNotNull(factory);
    Assertions.assertSame(factory, BalancerMode.DISTRIBUTING_ROUND_ROBIN.toFactory());
  }

  /** Returns a context that is never used: the factory fails before the pool is touched. */
  private static TarantoolBalancerCtx emptyCtx() {
    return new TarantoolBalancerCtx() {
      @Override
      public IProtoClientPool pool() {
        return null;
      }

      @Override
      public Timer timer() {
        return null;
      }
    };
  }
}
