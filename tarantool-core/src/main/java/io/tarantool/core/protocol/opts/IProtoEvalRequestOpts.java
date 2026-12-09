/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.core.protocol.opts;

import java.time.Duration;
import java.util.function.Consumer;

import io.tarantool.core.protocol.Handlers;
import io.tarantool.core.protocol.IProtoMessage;
import io.tarantool.core.protocol.IProtoRequestOpts;

public class IProtoEvalRequestOpts extends IProtoRequestOpts {

  public static final IProtoEvalRequestOpts DEFAULT =
      IProtoEvalRequestOpts.empty().withRequestTimeout(Duration.ofSeconds(5).toMillis());

  private Long threadId;

  public static IProtoEvalRequestOpts empty() {
    return new IProtoEvalRequestOpts();
  }

  public static IProtoEvalRequestOpts from(IProtoRequestOpts opts) {
    return empty()
        .withHandlers(opts.getHandlers())
        .withPushHandler(opts.getPushHandler())
        .withRequestTimeout(opts.getRequestTimeout())
        .withStreamId(opts.getStreamId());
  }

  /**
   * Sets the target application thread for the {@code eval} request.
   *
   * <p>Supported since Tarantool {@code 3.8.0}; requires application threads to be configured on
   * the server ({@code box.cfg.app_threads} / the {@code experimental.threads} module). When the
   * field is absent the server routes the request to the transactional ({@code tx}) thread.
   *
   * <p>Setting a {@code thread_id} for a non-existent thread fails on the server with the {@code
   * NO_SUCH_THREAD} error.
   *
   * @param threadId the target application thread id, or {@code null} to omit the header field
   * @return this opts instance
   * @throws IllegalArgumentException if {@code threadId} is negative
   * @since Tarantool 3.8.0
   */
  public IProtoEvalRequestOpts withThreadId(Long threadId) {
    if (threadId != null && threadId < 0) {
      throw new IllegalArgumentException("threadId must be >= 0");
    }
    this.threadId = threadId;
    return this;
  }

  @Override
  public IProtoEvalRequestOpts withRequestTimeout(long timeoutMs) {
    super.withRequestTimeout(timeoutMs);
    return this;
  }

  @Override
  public IProtoEvalRequestOpts withPushHandler(Consumer<IProtoMessage> callback) {
    super.withPushHandler(callback);
    return this;
  }

  @Override
  public IProtoEvalRequestOpts withStreamId(Long streamId) {
    super.withStreamId(streamId);
    return this;
  }

  @Override
  public IProtoEvalRequestOpts withHandlers(Handlers handlers) {
    super.withHandlers(handlers);
    return this;
  }

  public Long threadId() {
    return this.threadId;
  }
}
