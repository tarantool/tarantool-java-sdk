/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client;

/** Base implementation of {@link EvalOptions}. */
public class BaseEvalOptions extends BaseOptions implements EvalOptions {

  protected final Long threadId;

  protected BaseEvalOptions(long timeout, Long streamId, Long threadId) {
    super(timeout, streamId);
    this.threadId = threadId;
  }

  public Long threadId() {
    return this.threadId;
  }

  public static Builder builder() {
    return new Builder();
  }

  public static class Builder extends BaseOptions.Builder {

    protected Long threadId;

    /**
     * Sets the target application thread id (Tarantool 3.8.0+), or {@code null} to omit it.
     *
     * @param threadId target thread id, or {@code null}
     * @return this builder
     * @throws IllegalArgumentException if {@code threadId} is negative
     * @since Tarantool 3.8.0
     */
    public Builder withThreadId(Long threadId) {
      if (threadId != null && threadId < 0) {
        throw new IllegalArgumentException("threadId must be >= 0");
      }
      this.threadId = threadId;
      return this;
    }

    public Long threadId() {
      return this.threadId;
    }

    @Override
    public Builder withTimeout(long timeout) {
      super.withTimeout(timeout);
      return this;
    }

    @Override
    public Builder withStreamId(long streamId) {
      super.withStreamId(streamId);
      return this;
    }

    @Override
    public BaseEvalOptions build() {
      return new BaseEvalOptions(this.timeout, this.streamId, this.threadId);
    }
  }
}
