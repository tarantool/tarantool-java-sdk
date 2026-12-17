/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client.box;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.fasterxml.jackson.core.type.TypeReference;

import io.tarantool.client.ClientType;
import io.tarantool.client.Options;
import io.tarantool.client.TarantoolClient;
import io.tarantool.client.TarantoolVersion;
import io.tarantool.client.box.bind.BindParameters;
import io.tarantool.core.protocol.requests.IProtoConstant;
import io.tarantool.mapping.BaseTarantoolJacksonMapping;
import io.tarantool.mapping.sql.ExecuteResult;
import io.tarantool.mapping.sql.PreparedStatementInfo;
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

  /**
   * Prepares (compiles and caches) a SQL statement on the Tarantool server using default request
   * options.
   *
   * <p>Under the hood, this sends an {@link IProtoConstant#IPROTO_TYPE_PREPARE} request containing
   * the {@link IProtoConstant#IPROTO_SQL_SQL_TEXT} key. The returned {@link PreparedStatementInfo}
   * contains the generated {@code statementId} (valid within the current connection/session) along
   * with result column and bind parameter metadata.
   *
   * <p>Example:
   *
   * <pre>{@code
   * SqlPreparedStmtInfo stmtInfo = client.prepare("SELECT id, name FROM users WHERE id = ?").join();
   * try {
   *     client.execute(stmtInfo.getStatementId(), List.of(42)).join();
   * } finally {
   *     client.unprepare(stmtInfo.getStatementId()).join();
   * }
   * }</pre>
   *
   * @param statementText the SQL query string to prepare
   * @return a {@link CompletableFuture} that completes with {@link PreparedStatementInfo}
   *     containing the statement ID and metadata, or completes exceptionally if the SQL syntax is
   *     invalid or execution fails
   * @see #prepare(String, Options)
   * @see #unprepare(Long)
   */
  default CompletableFuture<PreparedStatementInfo> prepare(String statementText) {
    return prepare(statementText, DEFAULT_REQUEST_OPTIONS);
  }

  /**
   * Prepares (compiles and caches) a SQL statement on the Tarantool server with custom request
   * options.
   *
   * <p>Under the hood, this sends an {@link IProtoConstant#IPROTO_TYPE_PREPARE} request containing
   * the {@link IProtoConstant#IPROTO_SQL_SQL_TEXT} key. The returned {@link PreparedStatementInfo}
   * contains the generated {@code statementId} (valid within the current connection/session) along
   * with result column and bind parameter metadata.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Options options = BaseOptions.builder()
   *                              .withTimeout(5_000L)
   *                              .build();
   *
   * SqlPreparedStmtInfo stmtInfo = client.prepare("SELECT id, name FROM users WHERE id = ?", options).get();
   * try {
   *     client.execute(stmtInfo.getStatementId(), List.of(42)).join();
   * } finally {
   *     client.unprepare(stmtInfo.getStatementId()).join();
   * }
   * }</pre>
   *
   * @param statementText the SQL query string to prepare
   * @param options request execution options
   * @return a {@link CompletableFuture} that completes with {@link PreparedStatementInfo}
   *     containing the statement ID and metadata, or completes exceptionally if the SQL syntax is
   *     invalid or execution fails
   * @see #prepare(String)
   * @see #unprepare(Long, Options)
   */
  CompletableFuture<PreparedStatementInfo> prepare(String statementText, Options options);

  /**
   * Executes an SQL statement passed as text and returns the result in raw form: each result row is
   * a list of column values.
   *
   * <p>To ensure an SQL transaction ({@code START TRANSACTION} … {@code COMMIT} / {@code ROLLBACK})
   * is not interrupted between queries, all its statements must be executed within the same stream:
   * specify the same stream identifier in the options ({@code
   * BaseOptions.builder().withStreamId(...)}).
   *
   * <p>Example:
   *
   * <pre>{@code
   * BindParameters params = BaseBindParameters.builder()
   *                                           .bindPositionalValues(1, "two", true)
   *                                           .build();
   * // by default
   * Options options = BaseOptions.builder().build();
   * ExecuteResult<List<List<?>>> result = client.execute("SELECT ?, ?, ?", params, options).join();
   * }</pre>
   *
   * <p>Example for a data-modifying statement:
   *
   * <pre>{@code
   * // by default
   * Options options = BaseOptions.builder().build();
   * String sql = "INSERT INTO \"test_sql\" (\"name\") VALUES ('Bob')";
   * ExecuteResult<List<List<?>>> result = client.execute(sql, BaseBindParameters.EMPTY, options).join();
   * }</pre>
   *
   * @param statementText the SQL statement text
   * @param parameters the values bound to the statement placeholders
   * @param options the statement execution options
   * @return a {@link CompletableFuture} that completes with the execution result, or exceptionally
   *     if an error occurs
   * @throws NullPointerException if {@code statementText}, {@code parameters}, or {@code options}
   *     is {@code null}
   * @see #execute(String, BindParameters, Options, Class)
   * @see #execute(String, BindParameters, Options, TypeReference)
   */
  default CompletableFuture<ExecuteResult<List<List<?>>>> execute(
      String statementText, BindParameters parameters, Options options) {
    return execute(statementText, parameters, options, BaseTarantoolJacksonMapping.RAW_LIST_LIST);
  }

  /**
   * Executes a prepared SQL statement by its identifier and returns the result in raw form: each
   * result row is a list of column values.
   *
   * <p>Example:
   *
   * <pre>{@code
   * String preparedStatement = "SELECT \"id\", \"name\" FROM \"test_sql\" WHERE \"id\" = ?";
   * // by default
   * Options options = BaseOptions.builder().build();
   *
   * PreparedStatementInfo info = client.prepare(preparedStatement).join();
   * try {
   *     BindParameters parameters = BaseBindParameters.builder().bindPositional(1).build();
   *     ExecuteResult<List<List<?>>> result = client.execute(info.id(), parameters, options).join();
   * } finally {
   *     client.unprepare(info.id()).join();
   * }
   * }</pre>
   *
   * @param statementId the prepared statement identifier obtained from {@link #prepare(String)}
   * @param parameters the values bound to the statement placeholders
   * @param options the statement execution options
   * @return a {@link CompletableFuture} that completes with the execution result, or exceptionally
   *     if an error occurs
   * @throws NullPointerException if {@code statementId}, {@code parameters}, or {@code options} is
   *     {@code null}
   * @see #execute(String, BindParameters, Options)
   * @see #prepare(String)
   */
  default CompletableFuture<ExecuteResult<List<List<?>>>> execute(
      Long statementId, BindParameters parameters, Options options) {
    return execute(statementId, parameters, options, BaseTarantoolJacksonMapping.RAW_LIST_LIST);
  }

  /**
   * Executes an SQL statement passed as text and maps each result row to an object of type {@code
   * T} (type {@code T} must be serializable with {@code @JsonFormat(shape =
   * JsonFormat.Shape.ARRAY)}).
   *
   * <p>Mapping is performed by Jackson according to the rules of the target class (for example,
   * annotated with {@code JsonFormat} in {@code ARRAY} shape), so the order of class fields must
   * match the order of columns in the query or be explicitly specified using the appropriate
   * annotations.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // by default
   * Options options = BaseOptions.builder().build();
   *
   * String statement = "SELECT * FROM \"person\" WHERE \"id\" = :id";
   * BindParameters parameters = BaseBindParameters.builder()
   *                                               .bindNamed(":id", 1)
   *                                               .build();
   *
   * ExecuteResult<List<Person>> result = client.execute(statement, parameters, options, Person.class).join();
   *
   * List<Person> persons = result.data().orElseThrow();
   * }</pre>
   *
   * @param <T> the type of object to which a result row is mapped
   * @param statementText the SQL statement text
   * @param parameters the values bound to the statement placeholders
   * @param options the statement execution options
   * @param entity the class of the object to which a result row is mapped
   * @return a {@link CompletableFuture} that completes with the execution result, or exceptionally
   *     if an error occurs
   * @throws NullPointerException if {@code statementText}, {@code parameters}, {@code options}, or
   *     {@code entity} is {@code null}
   * @see #execute(String, BindParameters, Options)
   * @see #execute(String, BindParameters, Options, TypeReference)
   */
  <T> CompletableFuture<ExecuteResult<List<T>>> execute(
      String statementText, BindParameters parameters, Options options, Class<T> entity);

  /**
   * Executes a prepared SQL statement by its identifier and maps each result row to an object of
   * type {@code T} (type {@code T} must be serializable with {@code @JsonFormat(shape =
   * JsonFormat.Shape.ARRAY)}).
   *
   * <p>Mapping rules and result shape are the same as in {@link #execute(String, BindParameters,
   * Options, Class)}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // by default
   * Options options = BaseOptions.builder().build();
   *
   * BindParameters parameters = BaseBindParameters.builder()
   *                                               .bindPositional(1)
   *                                               .build();
   *
   * String preparedStatement = "SELECT * FROM \"person\" WHERE \"id\" = ?";
   * PreparedStatementInfo info = client.prepare(preparedStatement).join();
   * try {
   *     ExecuteResult<List<Person>> result = client.execute(info.id(), parameters, options, Person.class).join();
   * } finally {
   *     client.unprepare(info.id()).join();
   * }
   * }</pre>
   *
   * @param <T> the type of object to which a result row is mapped
   * @param statementId the prepared statement identifier obtained from {@link #prepare(String)}
   * @param parameters the values bound to the statement placeholders
   * @param options the statement execution options
   * @param entity the class of the object to which a result row is mapped
   * @return a {@link CompletableFuture} that completes with the execution result, or exceptionally
   *     if the query fails or the response cannot be mapped to {@code entity}
   * @throws NullPointerException if {@code statementId}, {@code parameters}, {@code options}, or
   *     {@code entity} is {@code null}
   * @see #execute(String, BindParameters, Options, Class)
   * @see #prepare(String)
   */
  <T> CompletableFuture<ExecuteResult<List<T>>> execute(
      Long statementId, BindParameters parameters, Options options, Class<T> entity);

  /**
   * Executes an SQL statement passed as text and maps the entire result to type {@code T}—allowing
   * you to specify not only the row type, but also the container, such as {@code List<Person>} or
   * {@code Set<Person>}.
   *
   * <p>The row type nested in {@code T} is mapped the same way as in {@link #execute(String,
   * BindParameters, Options, Class)}: a plain POJO is not enough, it must be serializable with
   * {@code @JsonFormat(shape = JsonFormat.Shape.ARRAY)}, and the order of its fields must match the
   * order of columns in the query or be explicitly specified using the appropriate annotations.
   *
   * <p>Example:
   *
   * <pre>{@code
   * //by default
   * Options options = BaseOptions.builder().build();
   *
   * String statement = "SELECT * FROM \"person\"";
   * TypeReference<List<Person>> type = new TypeReference<List<Person>>() {};
   *
   * ExecuteResult<List<Person>> result = client.execute(statement, BaseBindParameters.EMPTY, options, type).join();
   *
   * List<Person> persons = result.data().orElseThrow();
   * }</pre>
   *
   * @param <T> the type of the entire query result (the {@code IPROTO_DATA} value)
   * @param statementText the SQL statement text
   * @param parameters the values bound to the statement placeholders
   * @param options the statement execution options
   * @param entity the query result type
   * @return a {@link CompletableFuture} that completes with the execution result, or exceptionally
   *     if the query fails or the response cannot be mapped to {@code entity}
   * @throws NullPointerException if {@code statementText}, {@code parameters}, {@code options}, or
   *     {@code entity} is {@code null}
   * @see #execute(String, BindParameters, Options)
   * @see #execute(String, BindParameters, Options, Class)
   */
  <T> CompletableFuture<ExecuteResult<T>> execute(
      String statementText, BindParameters parameters, Options options, TypeReference<T> entity);

  /**
   * Executes a prepared SQL statement by its identifier and maps the entire result to type {@code
   * T}—allowing you to specify not only the row type, but also the container, such as {@code
   * List<Person>} or {@code Set<Person>}.
   *
   * <p>The row type nested in {@code T} is mapped the same way as in {@link #execute(Long,
   * BindParameters, Options, Class)}: a plain POJO is not enough, it must be serializable with
   * {@code @JsonFormat(shape = JsonFormat.Shape.ARRAY)}, and the order of its fields must match the
   * order of columns in the query or be explicitly specified using the appropriate annotations.
   *
   * <p>Example:
   *
   * <pre>{@code
   * //by default
   * Options options = BaseOptions.builder().build();
   *
   * String preparedStatement = "SELECT * FROM \"person\" WHERE \"id\" = ?";
   * PreparedStatementInfo info = client.prepare(preparedStatement).join();
   * BindParameters parameters = BaseBindParameters.builder().bindPositional(1).build();
   * TypeReference<List<Person>> type = new TypeReference<List<Person>>() {};
   * try {
   *     ExecuteResult<List<Person>> result = client.execute(info.id(), parameters, options, type).join();
   * } finally {
   *     client.unprepare(info.id()).join();
   * }
   * }</pre>
   *
   * @param <T> the type of the entire query result (the {@code IPROTO_DATA} value)
   * @param statementId the prepared statement identifier obtained from {@link #prepare(String)}
   * @param parameters the values bound to the statement placeholders
   * @param options the statement execution options
   * @param entity the query result type
   * @return a {@link CompletableFuture} that completes with the execution result, or exceptionally
   *     if the query fails or the response cannot be mapped to {@code entity}
   * @throws NullPointerException if {@code statementId}, {@code parameters}, {@code options}, or
   *     {@code entity} is {@code null}
   * @see #execute(String, BindParameters, Options, TypeReference)
   * @see #prepare(String)
   */
  <T> CompletableFuture<ExecuteResult<T>> execute(
      Long statementId, BindParameters parameters, Options options, TypeReference<T> entity);
}
