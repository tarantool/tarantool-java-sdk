/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.balancer;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import io.tarantool.core.IProtoClient;
import io.tarantool.pool.IProtoClientPool;

public interface TarantoolBalancer {

  /** Default balancer class. */
  Class<? extends TarantoolBalancer> DEFAULT_BALANCER_CLASS =
      TarantoolDistributingRoundRobinBalancer.class;

  /** Default balancer factory. */
  Function<TarantoolBalancerCtx, TarantoolBalancer> DEFAULT_BALANCER_FACTORY =
      factoryOf(DEFAULT_BALANCER_CLASS);

  /** Returns the next connection to execute the request. Method must be thread-safe */
  CompletableFuture<IProtoClient> getNext();

  /**
   * Returns the connection pool from which the connections will be returned by the method {@link
   * #getNext()}
   */
  IProtoClientPool getPool();

  /** Closes connection pool and other resources. */
  void close() throws Exception;

  /**
   * Creates a factory that instantiates the given balancer class via its public constructor
   * accepting a single {@link IProtoClientPool} argument.
   *
   * @param clazz balancer class to instantiate, never null
   * @return balancer factory, never null
   * @throws NullPointerException if the class is null
   * @apiNote The constructor is looked up and invoked when the factory is applied, i.e. when the
   *     client is being built. If the class has no suitable constructor or the constructor throws,
   *     the factory throws {@link IllegalArgumentException} with the original cause attached.
   */
  static Function<TarantoolBalancerCtx, TarantoolBalancer> factoryOf(
      Class<? extends TarantoolBalancer> clazz) {
    Objects.requireNonNull(clazz, "Balancer class must not be null");
    return ctx -> {
      try {
        Constructor<? extends TarantoolBalancer> constructor =
            clazz.getConstructor(IProtoClientPool.class);
        return constructor.newInstance(ctx.pool());
      } catch (NoSuchMethodException
          | InvocationTargetException
          | InstantiationException
          | IllegalAccessException e) {
        throw new IllegalArgumentException(
            "Failed to create balancer of type " + clazz.getName(), e);
      }
    };
  }
}
