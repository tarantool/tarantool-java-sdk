/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.core.protocol.requests;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import org.msgpack.core.MessageBufferPacker;
import org.msgpack.value.MapValue;
import org.msgpack.value.Value;
import org.msgpack.value.ValueFactory;

/**
 * Request to deallocate a prepared SQL statement (unprepare) in the IPROTO protocol.
 *
 * <p>Tarantool's IPROTO protocol does not define a separate request type code for {@code
 * unprepare}. Instead, removing a compiled statement from the session cache uses the exact same
 * request type as preparing one — {@link IProtoConstant#IPROTO_TYPE_PREPARE}).
 *
 * <p>The server behavior is determined by the key passed in the packet body:
 *
 * <ul>
 *   <li>If {@code IPROTO_SQL_TEXT} ({@code 0x40}) is provided, the server compiles and caches the
 *       SQL query (prepare).
 *   <li>If {@code IPROTO_STMT_ID} ({@code 0x43}) is provided without the SQL text, the server
 *       deallocates the previously prepared statement with the given ID (unprepare) and returns an
 *       empty response ({@code IPROTO_OK}).
 * </ul>
 *
 * @see IProtoPrepare
 * @see IProtoConstant#IPROTO_TYPE_PREPARE
 */
public class IProtoUnprepare extends IProtoBaseRequest {

  private final Long statementId;

  public IProtoUnprepare(Long statementId, Long streamId) {
    super();
    this.setStreamId(streamId);

    if (statementId == null || statementId < 0) {
      throw new IllegalArgumentException(
          "statementId must be an unsigned integer, got: " + statementId);
    }
    this.statementId = statementId;
  }

  @Override
  public byte[] getPacket(MessageBufferPacker packer) throws IOException {
    preparePacker(packer);
    packer.addPayload(IProtoConstant.RAW_MAP_HEADER_WITH_ONE_ITEM);

    packer.addPayload(IProtoConstant.RAW_IPROTO_SQL_STMT_ID); // key
    packer.packLong(this.statementId); // value

    return getPacketFromBase(packer);
  }

  @Override
  public MapValue getBody() {
    Map<Value, Value> map = new HashMap<>();
    map.put(IProtoConstant.MP_IPROTO_SQL_STMT_ID, ValueFactory.newInteger(this.statementId));
    return ValueFactory.newMap(map);
  }

  @Override
  protected byte[] getRequestTypeRaw() {
    return IProtoConstant.RAW_IPROTO_TYPE_PREPARE;
  }

  @Override
  public int getRequestType() {
    return IProtoConstant.IPROTO_TYPE_PREPARE;
  }

  @Override
  public String toString() {
    if (this.stringBuilder == null) {
      this.stringBuilder = new StringBuilder();
      this.stringBuilder
          .append("IProtoUnprepare(syncId = ")
          .append(getSyncId())
          .append(", statementId = ")
          .append(this.statementId)
          .append(")");
    }
    return this.stringBuilder.toString();
  }
}
