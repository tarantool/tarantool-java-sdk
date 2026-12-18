/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.client.box.bind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Base realization of {@link BindParameters}. */
public class BaseBindParameters implements BindParameters {

  public static final BindParameters EMPTY = builder().build();

  private final List<Object> bindParams = new ArrayList<>(0);

  private BaseBindParameters(List<Object> bindParams) {
    this.bindParams.addAll(Objects.requireNonNull(bindParams));
  }

  @Override
  public List<Object> toList() {
    return this.bindParams;
  }

  public static Builder builder() {
    return new Builder();
  }

  @Override
  public boolean equals(Object o) {
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    BaseBindParameters that = (BaseBindParameters) o;
    return Objects.equals(bindParams, that.bindParams);
  }

  @Override
  public String toString() {
    return "BaseBindParameters{" + "bindParams=" + bindParams + '}';
  }

  @Override
  public int hashCode() {
    return Objects.hashCode(bindParams);
  }

  public static final class Builder {

    private final List<Object> params = new ArrayList<>(0);

    private Builder() {}

    /**
     * Binds a positional parameter to the next anonymous placeholder ({@code ?}) of the statement.
     * Positional parameters are matched with placeholders in the order in which they were added to
     * the builder.
     *
     * <p>Example:
     *
     * <pre>{@code
     * // SELECT * FROM "test_sql" WHERE "id" = ? AND "score" > ?
     * BindParameters parameters = BaseBindParameters.builder()
     *                                               .bindPositional(1)
     *                                                .bindPositional(10.5)
     *                                                .build();
     * }</pre>
     *
     * @param value value of the parameter; {@code null} is bound as SQL {@code NULL}. Arrays and
     *     maps are not supported as values
     */
    public Builder bindPositional(Object value) {
      this.params.add(value);
      return this;
    }

    /**
     * Binds several positional parameters at once. It is equivalent to calling {@link
     * #bindPositional(Object)} for every value in the given order.
     *
     * <p>Example:
     *
     * <pre>{@code
     * // INSERT INTO "test_sql" ("name", "score") VALUES (?, ?)
     * BindParameters parameters = BaseBindParameters.builder()
     *                                               .bindPositionalValues("Bob", 7.5)
     *                                               .build();
     * }</pre>
     *
     * @param values values of the parameters; an empty array adds nothing, a {@code null} element
     *     is bound as SQL {@code NULL}
     * @throws NullPointerException if {@code values} itself is {@code null}
     */
    public Builder bindPositionalValues(Object... values) {
      this.params.addAll(Arrays.asList(Objects.requireNonNull(values)));
      return this;
    }

    /**
     * Binds a named parameter. The parameter is matched with a placeholder by name, so the order of
     * named parameters does not matter. Named and positional parameters may be mixed in one
     * statement.
     *
     * <p>The name must be written exactly as the placeholder is written in the statement, i.e. with
     * the leading colon: {@code ":id"} for {@code :id}. The server rejects a name without the
     * prefix ({@code "id"}).
     *
     * <p>Example:
     *
     * <pre>{@code
     * // SELECT * FROM "test_sql" WHERE "id" = :id AND "name" = :name
     * BindParameters parameters = BaseBindParameters.builder()
     *                                               .bindNamed(":id", 1)
     *                                               .bindNamed(":name", "Bob")
     *                                               .build();
     *
     * // named and positional parameters may be mixed:
     * // SELECT * FROM "test_sql" WHERE "id" = ? AND "name" = :name
     * BindParameters mixed = BaseBindParameters.builder()
     *                                          .bindPositional(1)
     *                                          .bindNamed(":name", "Bob")
     *                                          .build();
     * }</pre>
     *
     * @param name name of the parameter including the prefix, e.g. {@code ":id"}
     * @param value value of the parameter; {@code null} is bound as SQL {@code NULL}. Arrays and
     *     maps are not supported as values
     * @throws NullPointerException if {@code name} is {@code null}
     */
    public Builder bindNamed(String name, Object value) {
      this.params.add(Collections.singletonMap(Objects.requireNonNull(name), value));
      return this;
    }

    /**
     * Binds several named parameters at once. It is equivalent to calling {@link #bindNamed(String,
     * Object)} for every entry of the map in its iteration order. The order only matters for
     * readability and for tests, because named parameters are matched by name.
     *
     * <p>Every key must include the prefix, as described in {@link #bindNamed(String, Object)}.
     *
     * <p>Example:
     *
     * <pre>{@code
     * // SELECT * FROM "test_sql" WHERE "id" = :id AND "name" = :name
     * Map<String, Object> values = new HashMap<>();
     * values.put(":id", 1);
     * values.put(":name", "Bob");
     * BindParameters parameters = BaseBindParameters.builder()
     *                                               .bindNamedValues(values)
     *                                               .build();
     * }</pre>
     *
     * @param namedValues parameter names (with prefix) mapped to their values
     */
    public Builder bindNamedValues(Map<String, Object> namedValues) {
      this.params.addAll(
          namedValues.entrySet().stream()
              .map(e -> Collections.singletonMap(e.getKey(), e.getValue()))
              .collect(Collectors.toList()));
      return this;
    }

    public BaseBindParameters build() {
      return new BaseBindParameters(this.params);
    }
  }
}
