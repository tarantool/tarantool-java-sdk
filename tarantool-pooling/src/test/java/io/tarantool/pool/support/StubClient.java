/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.pool.support;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.mockito.Mockito;
import org.msgpack.core.MessageBufferPacker;
import org.msgpack.core.MessagePack;
import org.msgpack.value.MapValue;
import org.msgpack.value.ValueFactory;

import io.tarantool.core.IProtoClient;
import io.tarantool.core.protocol.IProtoRawResponse;
import io.tarantool.core.protocol.IProtoRequestOpts;
import io.tarantool.core.protocol.IProtoResponse;
import io.tarantool.core.protocol.requests.IProtoAuth.AuthType;
import io.tarantool.core.protocol.requests.IProtoConstant;

/**
 * A stubbed {@link IProtoClient} whose ping answers are scripted by the test.
 *
 * <p>The heartbeat policy checks the availability of a node with the client of the connection view,
 * so the test must be able to decide what the node answers: a successful ping, a failed ping, a
 * ping that hangs forever, a ping with a specific response body, or a ping whose answer is
 * delivered by the test at a chosen moment.
 *
 * <p>The answers are taken from the queue in the order of their scripting. When the queue is empty,
 * the default answer is used: a successful ping for {@link #create()}, a failed ping for {@link
 * #failing(Throwable)}.
 *
 * <p>The stub also scripts the steps a pool entry makes to connect the client: {@code connect},
 * {@code authorize}, {@code awaitConnectionReady} and {@code close}. Every such step succeeds
 * immediately by default. The first check of a connection without a user is a ping, so it is
 * scripted with the ping answers.
 */
public final class StubClient {

  private final IProtoClient client;
  private final Queue<Supplier<CompletableFuture<IProtoResponse>>> outcomes =
      new ConcurrentLinkedQueue<>();
  private final AtomicInteger pingCount = new AtomicInteger();
  private final AtomicInteger connectCalls = new AtomicInteger();
  private final AtomicInteger authorizeCalls = new AtomicInteger();
  private final AtomicInteger readyCalls = new AtomicInteger();
  private final AtomicInteger closeCalls = new AtomicInteger();
  private volatile Supplier<CompletableFuture<IProtoResponse>> defaultOutcome;
  private volatile Supplier<CompletableFuture<Void>> connectOutcome = StubClient::done;
  private volatile Supplier<CompletableFuture<IProtoResponse>> authorizeOutcome =
      StubClient::okResponse;
  private volatile Supplier<CompletableFuture<Void>> readyOutcome = StubClient::done;
  private volatile Exception closeFailure;
  private volatile String lastUser;
  private volatile String lastPassword;

  private StubClient() {
    this.client = Mockito.mock(IProtoClient.class);
    this.defaultOutcome = StubClient::okResponse;
    Mockito.when(this.client.ping(Mockito.any(IProtoRequestOpts.class)))
        .thenAnswer(invocation -> nextOutcome());
    Mockito.when(this.client.ping()).thenAnswer(invocation -> nextOutcome());
    Mockito.when(
            this.client.connect(
                Mockito.any(InetSocketAddress.class), Mockito.anyLong(), Mockito.anyBoolean()))
        .thenAnswer(
            invocation -> {
              this.connectCalls.incrementAndGet();
              return this.connectOutcome.get();
            });
    Mockito.when(
            this.client.authorize(Mockito.anyString(), Mockito.any(), Mockito.any(AuthType.class)))
        .thenAnswer(
            invocation -> {
              this.authorizeCalls.incrementAndGet();
              final Object[] args = invocation.getArguments();
              this.lastUser = (String) args[0];
              this.lastPassword = (String) args[1];
              return this.authorizeOutcome.get();
            });
    Mockito.when(this.client.awaitConnectionReady())
        .thenAnswer(
            invocation -> {
              this.readyCalls.incrementAndGet();
              return this.readyOutcome.get();
            });
    try {
      Mockito.doAnswer(
              invocation -> {
                this.closeCalls.incrementAndGet();
                final Exception failure = this.closeFailure;
                if (failure != null) {
                  throw failure;
                }
                return null;
              })
          .when(this.client)
          .close();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Creates a stub whose ping always succeeds.
   *
   * @return the stub instance
   */
  public static StubClient create() {
    return new StubClient();
  }

  /**
   * Creates a stub whose ping always fails with the given cause.
   *
   * @param cause the cause of the ping failure
   * @return the stub instance
   */
  public static StubClient failing(Throwable cause) {
    final StubClient stub = new StubClient();
    stub.defaultOutcome = () -> failedResponse(cause);
    return stub;
  }

  /**
   * Builds a response with an empty body, just like the one returned by {@code IPROTO_PING}.
   *
   * @return the response instance
   */
  public static IProtoResponse emptyBodyResponse() {
    final MapValue header =
        ValueFactory.newMap(
            ValueFactory.newInteger(IProtoConstant.IPROTO_REQUEST_TYPE),
            ValueFactory.newInteger(IProtoConstant.IPROTO_OK));
    try (final MessageBufferPacker packer = MessagePack.newDefaultBufferPacker()) {
      packer.packValue(header);
      final byte[] headerBytes = packer.toByteArray();
      final byte[] packet = new byte[headerBytes.length + 1];
      System.arraycopy(headerBytes, 0, packet, 0, headerBytes.length);
      // an empty map, the body of a successful IPROTO_PING response
      packet[headerBytes.length] = (byte) 0x80;
      return new IProtoRawResponse(header, packet, headerBytes.length);
    } catch (IOException e) {
      throw new IllegalStateException("Failed to build a ping response", e);
    }
  }

  /**
   * Returns the stubbed client to be used as the client of a connection view.
   *
   * @return the stubbed client
   */
  public IProtoClient client() {
    return this.client;
  }

  /**
   * Makes the next ping succeed.
   *
   * @return this stub instance
   */
  public StubClient nextPingSucceeds() {
    this.outcomes.add(StubClient::okResponse);
    return this;
  }

  /**
   * Makes the next ping fail with the given cause.
   *
   * @param cause the cause of the ping failure
   * @return this stub instance
   */
  public StubClient nextPingFails(Throwable cause) {
    this.outcomes.add(() -> failedResponse(cause));
    return this;
  }

  /**
   * Makes the next ping hang: the returned future is never completed.
   *
   * @return this stub instance
   */
  public StubClient nextPingHangs() {
    this.outcomes.add(CompletableFuture::new);
    return this;
  }

  /**
   * Makes the next ping return the given response.
   *
   * @param response the response to return
   * @return this stub instance
   */
  public StubClient nextPingReturns(IProtoResponse response) {
    this.outcomes.add(() -> CompletableFuture.completedFuture(response));
    return this;
  }

  /**
   * Makes the next ping return the given future.
   *
   * <p>The future is returned as is, so the test keeps the control over the moment of the answer:
   * the heartbeat reacts to the ping only when the future is completed. A future that is never
   * completed makes the ping hang forever.
   *
   * @param future the future to return from the next ping
   * @return this stub instance
   */
  public StubClient nextPingReturnsFuture(CompletableFuture<IProtoResponse> future) {
    this.outcomes.add(() -> future);
    return this;
  }

  /**
   * Makes {@code connect} fail with the given cause.
   *
   * @param cause the cause of the failure
   * @return this stub instance
   */
  public StubClient connectFails(Throwable cause) {
    this.connectOutcome = () -> failed(cause);
    return this;
  }

  /**
   * Makes {@code connect} throw synchronously, without returning a future.
   *
   * @param exception the exception to throw
   * @return this stub instance
   */
  public StubClient connectThrows(RuntimeException exception) {
    this.connectOutcome =
        () -> {
          throw exception;
        };
    return this;
  }

  /**
   * Makes {@code connect} return the given future: the test completes it at a chosen moment.
   *
   * @param future the future to return
   * @return this stub instance
   */
  public StubClient connectReturns(CompletableFuture<Void> future) {
    this.connectOutcome = () -> future;
    return this;
  }

  /**
   * Makes {@code connect} run the given supplier inside the call and return its future. The test
   * may use it to send an event to a machine from the middle of a transition.
   *
   * @param answer the supplier of the future
   * @return this stub instance
   */
  public StubClient connectAnswers(Supplier<CompletableFuture<Void>> answer) {
    this.connectOutcome = answer;
    return this;
  }

  /**
   * Makes {@code authorize} fail with the given cause.
   *
   * @param cause the cause of the failure
   * @return this stub instance
   */
  public StubClient authorizeFails(Throwable cause) {
    this.authorizeOutcome = () -> failed(cause);
    return this;
  }

  /**
   * Makes {@code awaitConnectionReady} fail with the given cause.
   *
   * @param cause the cause of the failure
   * @return this stub instance
   */
  public StubClient readyFails(Throwable cause) {
    this.readyOutcome = () -> failed(cause);
    return this;
  }

  /**
   * Makes {@code close} throw the given exception. The call is still counted.
   *
   * @param exception the exception to throw
   * @return this stub instance
   */
  public StubClient closeThrows(Exception exception) {
    this.closeFailure = exception;
    return this;
  }

  /**
   * Returns the count of the {@code connect} calls.
   *
   * @return the count of the calls
   */
  public int connectCalls() {
    return this.connectCalls.get();
  }

  /**
   * Returns the count of the {@code authorize} calls.
   *
   * @return the count of the calls
   */
  public int authorizeCalls() {
    return this.authorizeCalls.get();
  }

  /**
   * Returns the count of the {@code awaitConnectionReady} calls.
   *
   * @return the count of the calls
   */
  public int readyCalls() {
    return this.readyCalls.get();
  }

  /**
   * Returns the count of the {@code close} calls.
   *
   * @return the count of the calls
   */
  public int closeCalls() {
    return this.closeCalls.get();
  }

  /**
   * Returns the user passed to the last {@code authorize} call.
   *
   * @return the user or {@code null} if there was no call
   */
  public String lastUser() {
    return this.lastUser;
  }

  /**
   * Returns the password passed to the last {@code authorize} call.
   *
   * @return the password or {@code null} if there was no call
   */
  public String lastPassword() {
    return this.lastPassword;
  }

  private static CompletableFuture<Void> done() {
    return CompletableFuture.completedFuture(null);
  }

  private static <T> CompletableFuture<T> failed(Throwable cause) {
    final CompletableFuture<T> failed = new CompletableFuture<>();
    failed.completeExceptionally(cause);
    return failed;
  }

  /**
   * Returns the count of the pings that have been sent to the stub.
   *
   * @return the count of the pings
   */
  public int pingCount() {
    return this.pingCount.get();
  }

  private static CompletableFuture<IProtoResponse> okResponse() {
    return CompletableFuture.completedFuture(emptyBodyResponse());
  }

  private static CompletableFuture<IProtoResponse> failedResponse(Throwable cause) {
    final CompletableFuture<IProtoResponse> failed = new CompletableFuture<>();
    failed.completeExceptionally(cause);
    return failed;
  }

  private CompletableFuture<IProtoResponse> nextOutcome() {
    this.pingCount.incrementAndGet();
    final Supplier<CompletableFuture<IProtoResponse>> outcome = this.outcomes.poll();
    if (outcome == null) {
      return this.defaultOutcome.get();
    }
    return outcome.get();
  }
}
