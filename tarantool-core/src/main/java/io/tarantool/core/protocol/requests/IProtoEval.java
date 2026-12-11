/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.core.protocol.requests;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.msgpack.core.MessageBufferPacker;
import org.msgpack.value.ArrayValue;
import org.msgpack.value.MapValue;
import org.msgpack.value.Value;
import org.msgpack.value.ValueFactory;

import io.tarantool.core.protocol.opts.IProtoEvalRequestOpts;

public class IProtoEval extends IProtoBaseRequest {

  private final String expression;
  private final Long threadId;
  private ArrayValue args;
  private byte[] rawArgs;
  private byte[] rawFormats;

  @Deprecated
  public IProtoEval(String expression, ArrayValue args, Long streamId) {
    this.expression = expression;
    this.args = args;
    this.setStreamId(streamId);
    this.threadId = null;
  }

  @Deprecated
  public IProtoEval(String expression, byte[] args, Long streamId) {
    this.expression = expression;
    this.rawArgs = args;
    this.rawFormats = null;
    this.setStreamId(streamId);
    this.threadId = null;
  }

  @Deprecated
  public IProtoEval(String expression, byte[] args, byte[] formats, Long streamId) {
    this.expression = expression;
    this.rawArgs = args;
    this.rawFormats = formats;
    this.setStreamId(streamId);
    this.threadId = null;
  }

  public IProtoEval(String expression, ArrayValue args, IProtoEvalRequestOpts opts) {
    this.expression = expression;
    this.args = args;
    this.setStreamId(opts.getStreamId());
    this.threadId = opts.threadId();
  }

  public IProtoEval(String expression, byte[] args, IProtoEvalRequestOpts opts) {
    this.expression = expression;
    this.rawArgs = args;
    this.rawFormats = null;
    this.setStreamId(opts.getStreamId());
    this.threadId = opts.threadId();
  }

  public IProtoEval(String expression, byte[] args, byte[] formats, IProtoEvalRequestOpts opts) {
    this.expression = expression;
    this.rawArgs = args;
    this.rawFormats = formats;
    this.setStreamId(opts.getStreamId());
    this.threadId = opts.threadId();
  }

  @Override
  protected void packHeader(MessageBufferPacker packer) throws IOException {
    final int size;
    if (streamId == null && threadId == null) {
      size = 2;
    } else if (streamId == null || threadId == null) {
      size = 3;
    } else {
      size = 4;
    }

    packer.packMapHeader(size);
    packer.addPayload(IProtoConstant.RAW_IPROTO_REQUEST_TYPE);
    packer.addPayload(getRequestTypeRaw());

    packer.addPayload(IProtoConstant.RAW_IPROTO_SYNC_ID);
    packer.packLong(syncId);

    if (streamId != null) {
      packer.addPayload(IProtoConstant.RAW_IPROTO_STREAM_ID);
      packer.packLong(streamId);
    }

    if (threadId != null) {
      packer.addPayload(IProtoConstant.RAW_IPROTO_THREAD_ID);
      packer.packLong(threadId);
    }
  }

  @Override
  public MapValue getHeader() {
    Map<Value, Value> map = new HashMap<>();
    map.put(IProtoConstant.MP_IPROTO_REQUEST_TYPE, ValueFactory.newInteger(getRequestType()));
    map.put(IProtoConstant.MP_IPROTO_SYNC_ID, ValueFactory.newInteger(getSyncId()));
    if (streamId != null) {
      map.put(IProtoConstant.MP_IPROTO_STREAM_ID, ValueFactory.newInteger(streamId));
    }
    if (threadId != null) {
      map.put(IProtoConstant.MP_IPROTO_THREAD_ID, ValueFactory.newInteger(threadId));
    }
    return ValueFactory.newMap(map);
  }

  @Override
  public byte[] getPacket(MessageBufferPacker packer) throws IOException {
    preparePacker(packer);
    if (rawFormats == null) {
      packer.addPayload(IProtoConstant.RAW_MAP_HEADER_WITH_TWO_ITEMS);
    } else {
      packer.addPayload(IProtoConstant.RAW_MAP_HEADER_WITH_THREE_ITEMS);
      packer.packInt(IProtoConstant.IPROTO_TUPLE_FORMATS); // key
      packer.addPayload(rawFormats); // value
    }

    packer.addPayload(IProtoConstant.RAW_IPROTO_EXPR); // key
    packer.packString(expression); // value

    packer.addPayload(IProtoConstant.RAW_IPROTO_TUPLE); // key
    packValue(packer, rawArgs, args); // value

    return getPacketFromBase(packer);
  }

  @Override
  public MapValue getBody() {
    if (args == null) {
      return null;
    }

    Map<Value, Value> map = new HashMap<>();
    map.put(IProtoConstant.MP_IPROTO_EXPR, ValueFactory.newString(expression));
    map.put(IProtoConstant.MP_IPROTO_TUPLE, args);
    return ValueFactory.newMap(map);
  }

  @Override
  protected byte[] getRequestTypeRaw() {
    return IProtoConstant.RAW_IPROTO_TYPE_EVAL;
  }

  @Override
  public int getRequestType() {
    return IProtoConstant.IPROTO_TYPE_EVAL;
  }

  @Override
  public String toString() {
    if (this.stringBuilder == null) {
      this.stringBuilder = new StringBuilder();
      this.stringBuilder
          .append("IProtoEval(syncId = ")
          .append(getSyncId())
          .append(", expr = ")
          .append(expression)
          .append(", args = ")
          .append(args != null ? args : Arrays.toString(rawArgs));
      if (threadId != null) {
        this.stringBuilder.append(", threadId = ").append(threadId);
      }
      this.stringBuilder.append(")");
    }
    return this.stringBuilder.toString();
  }
}
