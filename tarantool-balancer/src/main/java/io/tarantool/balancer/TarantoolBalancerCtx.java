/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.balancer;

import io.netty.util.Timer;

import io.tarantool.pool.IProtoClientPool;

/** Context interface to create {@link TarantoolBalancer} balancers. */
public interface TarantoolBalancerCtx {

  /**
   * Returns a connection pool instance {@link IProtoClientPool}
   *
   * @return never null
   */
  IProtoClientPool pool();

  /**
   * A {@link Timer} object, convenient for implementing timers in load balancers.
   *
   * @return never null.
   * @implSpec must not terminate on the load balancer instance.
   */
  Timer timer();
}
