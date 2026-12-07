/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.balancer;

import java.util.function.Function;

import static io.tarantool.balancer.TarantoolBalancer.DEFAULT_BALANCER_CLASS;

/** Enumeration of balancer classes types that are used in the driver. */
public enum BalancerMode {

  /** Represents a TarantoolDistributingRoundRobinBalancer class. */
  DISTRIBUTING_ROUND_ROBIN(TarantoolDistributingRoundRobinBalancer.class),

  /** Represents a TarantoolRoundRobinBalancer class. */
  ROUND_ROBIN(TarantoolRoundRobinBalancer.class);

  private final Class<? extends TarantoolBalancer> balancerClass;

  private final Function<TarantoolBalancerCtx, TarantoolBalancer> balancerFactory;

  public static final BalancerMode DEFAULT_BALANCER_MODE =
      BalancerMode.valueOf(DEFAULT_BALANCER_CLASS);

  BalancerMode(Class<? extends TarantoolBalancer> balancerClass) {
    this.balancerClass = balancerClass;
    this.balancerFactory = TarantoolBalancer.factoryOf(balancerClass);
  }

  public static BalancerMode valueOf(Class<? extends TarantoolBalancer> balancerClass) {
    for (BalancerMode type : BalancerMode.values()) {
      if (balancerClass.equals(type.getBalancerClass())) {
        return type;
      }
    }
    throw new IllegalArgumentException(
        "The BalancerClass constant was not found for the specified class balancer.");
  }

  public Class<? extends TarantoolBalancer> getBalancerClass() {
    return balancerClass;
  }

  /**
   * Returns a factory that creates the balancer of this mode.
   *
   * @return balancer factory, never null. The same instance is returned for the same mode.
   */
  public Function<TarantoolBalancerCtx, TarantoolBalancer> toFactory() {
    return balancerFactory;
  }
}
