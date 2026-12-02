/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data.query;

import java.util.ArrayList;
import java.util.List;

import io.tarantool.client.crud.Condition;

/**
 * @author Artyom Dubinin
 */
public class Conditions extends ArrayList<Condition> implements List<Condition> {}
