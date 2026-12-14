/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client.box;

import java.util.concurrent.CompletableFuture;

import io.tarantool.client.ClientType;
import io.tarantool.client.Options;
import io.tarantool.client.TarantoolClient;
import io.tarantool.client.TarantoolVersion;
import io.tarantool.core.protocol.requests.IProtoConstant;
import io.tarantool.schema.TarantoolSchemaFetcher;

/**
 * Implements a contract for a client working with spaces through <a
 * href="https://www.tarantool.io/en/doc/latest/dev_guide/internals/box_protocol/">binary
 * protocol</a>.
 *
 * @author <a href="https://github.com/ArtDu">Artyom Dubinin</a>
 * @author <a href="https://github.com/nickkkccc">Nikolay Belonogov</a>
 */
public interface TarantoolBoxClient extends TarantoolClient {

  /** Default username for BOX client. */
  String DEFAULT_BOX_USERNAME = "guest";

  /** Default fetch schema policy. */
  boolean DEFAULT_FETCH_SCHEMA = true;

  /** Default ignore old schema version policy. */
  boolean DEFAULT_IGNORE_OLD_SCHEMA_VERSION = true;

  /**
   * Function returns {@link TarantoolBoxSpace space} with the identifier specified as the input
   * argument.
   *
   * @param id id of the {@link TarantoolBoxSpace space} that was requested.
   * @return {@link TarantoolBoxSpace} object.
   */
  TarantoolBoxSpace space(int id);

  /**
   * Function returns {@link TarantoolBoxSpace space} with the name specified as the input argument.
   *
   * @param name name of the {@link TarantoolBoxSpace space} that was requested.
   * @return {@link TarantoolBoxSpace} object.
   */
  TarantoolBoxSpace space(String name);

  /**
   * Special class that contains information about spaces.
   *
   * @return {@link TarantoolSchemaFetcher} object.
   */
  TarantoolSchemaFetcher getFetcher();

  /**
   * Returns {@link ClientType} of this client.
   *
   * @return {@link ClientType} object
   */
  default ClientType getType() {
    return ClientType.BOX;
  }

  /**
   * Returns {@link CompletableFuture} with TarantoolVersion.
   *
   * @return {@link CompletableFuture} object. If successful - future is completed with a
   *     TarantoolVersion structure, otherwise this future will be completed exceptionally.
   */
  CompletableFuture<TarantoolVersion> getServerVersion();

  /**
   * Deallocates a previously prepared SQL statement on the Tarantool server and removes it from the
   * session cache using default request options.
   *
   * <p>Under the hood, this sends an {@link IProtoConstant#IPROTO_TYPE_PREPARE} request containing
   * only the {@link IProtoConstant#IPROTO_SQL_STMT_ID} key.
   *
   * @param statementId the unique identifier of the prepared statement returned by {@code prepare}
   * @return a {@link CompletableFuture} that completes normally when the statement is deallocated,
   *     or completes exceptionally (e.g., with {@link IProtoConstant#IPROTO_ERR_WRONG_QUERY_ID} if
   *     the statement ID does not exist in the current session)
   * @see #unprepare(Long, Options)
   */
  default CompletableFuture<Void> unprepare(Long statementId) {
    return unprepare(statementId, DEFAULT_REQUEST_OPTIONS);
  }

  /**
   * Deallocates a previously prepared SQL statement on the Tarantool server and removes it from the
   * session cache using default request options.
   *
   * <p>Under the hood, this sends an {@link IProtoConstant#IPROTO_TYPE_PREPARE} request containing
   * only the {@link IProtoConstant#IPROTO_SQL_STMT_ID} key.
   *
   * @param statementId the unique identifier of the prepared statement returned by {@code prepare}
   * @param options request execution options
   * @return a {@link CompletableFuture} that completes normally when the statement is deallocated,
   *     or completes exceptionally (e.g., with {@link IProtoConstant#IPROTO_ERR_WRONG_QUERY_ID} if
   *     the statement ID does not exist in the current session)
   * @see #unprepare(Long)
   */
  CompletableFuture<Void> unprepare(Long statementId, Options options);
}
