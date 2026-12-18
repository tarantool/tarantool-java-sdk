/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.mapping.sql;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import org.msgpack.core.MessagePackException;
import org.msgpack.value.MapValue;
import org.msgpack.value.Value;

import io.tarantool.core.protocol.requests.IProtoConstant;

public class BaseExecuteResult<T> implements ExecuteResult<T> {

  private final T data;
  private final List<FieldMetadata> metadata;
  private final SqlInfo sqlInfo;

  public BaseExecuteResult(T data, List<FieldMetadata> metadata, SqlInfo sqlInfo) {
    this.data = data;
    this.metadata = metadata;
    this.sqlInfo = sqlInfo;
  }

  public static <T> BaseExecuteResult<T> of(T data, MapValue body) {
    final Map<Value, Value> rawAsMap =
        Objects.requireNonNull(body, "body of execute response must not be null!").map();
    final List<FieldMetadata> metadata =
        parseCollection(
            rawAsMap.get(IProtoConstant.MP_IPROTO_SQL_METADATA),
            IProtoConstant.MP_IPROTO_SQL_METADATA.toString(),
            BaseFieldMetadata::of);

    final SqlInfo sqlInfo =
        parseSqlInfo(
            rawAsMap.get(IProtoConstant.MP_IPROTO_SQL_SQL_INFO),
            IProtoConstant.MP_IPROTO_SQL_SQL_INFO.toString());

    return new BaseExecuteResult<>(data, metadata, sqlInfo);
  }

  @Override
  public List<FieldMetadata> metadata() {
    return this.metadata;
  }

  @Override
  public Optional<SqlInfo> sqlInfo() {
    return Optional.ofNullable(this.sqlInfo);
  }

  @Override
  public Optional<T> data() {
    return Optional.ofNullable(this.data);
  }

  @Override
  public boolean equals(Object o) {
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    BaseExecuteResult<?> that = (BaseExecuteResult<?>) o;
    return Objects.equals(data, that.data)
        && Objects.equals(metadata, that.metadata)
        && Objects.equals(sqlInfo, that.sqlInfo);
  }

  @Override
  public int hashCode() {
    return Objects.hash(data, metadata, sqlInfo);
  }

  @Override
  public String toString() {
    return "BaseSqlExecuteResult{"
        + "data="
        + data
        + ", metadata="
        + metadata
        + ", sqlInfo="
        + sqlInfo
        + '}';
  }

  private static <T> List<T> parseCollection(
      Value value, String name, Function<MapValue, T> entryFunc) {
    if (value == null || value.isNilValue()) {
      return Collections.emptyList();
    }

    final List<Value> entries = sneakyThrows(value::asArrayValue, name).list();
    if (entries.isEmpty()) {
      return Collections.emptyList();
    }

    final List<T> result = new ArrayList<>(entries.size());
    for (Value entry : entries) {
      final MapValue mapValue = sneakyThrows(entry::asMapValue, name);
      result.add(entryFunc.apply(mapValue));
    }
    return result;
  }

  private static SqlInfo parseSqlInfo(Value value, String name) {
    if (value == null || value.isNilValue()) {
      return null;
    }

    final MapValue infoAsMap = sneakyThrows(value::asMapValue, name);
    return BaseSqlInfo.of(infoAsMap);
  }

  private static <T> T sneakyThrows(Supplier<T> supplier, String name) {
    try {
      return supplier.get();
    } catch (Exception e) {
      throw new MessagePackException(String.format("'%s' parameter have wrong type!", name), e);
    }
  }
}
