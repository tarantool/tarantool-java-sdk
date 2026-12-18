/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client.box.bind;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Parameters of an SQL statement: the values bound to its placeholders.
 *
 * <p>Parameters are of two kinds:
 *
 * <ul>
 *   <li><b>positional</b> &mdash; bound to the anonymous placeholders {@code ?} in the order in
 *       which the placeholders appear in the statement;
 *   <li><b>named</b> &mdash; bound to the placeholder with the same name, e.g. {@code :id}. The
 *       name is written together with its prefix. Named parameters are matched by name, so their
 *       order does not matter.
 * </ul>
 *
 * <p>Both kinds may be used in one statement. Arrays and maps are not supported as values.
 *
 * @see BaseBindParameters
 */
public interface BindParameters {

  /**
   * Returns the parameters in the order they are passed to the statement. A positional parameter is
   * represented by its value, a named parameter by a map with a single entry {@code name -> value}.
   *
   * @return list of parameters, never {@code null}; empty if there are no parameters
   */
  @JsonValue
  List<Object> toList();
}
