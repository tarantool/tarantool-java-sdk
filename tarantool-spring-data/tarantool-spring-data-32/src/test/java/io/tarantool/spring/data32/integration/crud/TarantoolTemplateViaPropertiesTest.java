/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data32.integration.crud;

import org.springframework.boot.test.context.SpringBootTest;

import io.tarantool.spring.data32.integration.crud.CrudConfigurations.ViaPropertyFileConfiguration;

@SpringBootTest(classes = {ViaPropertyFileConfiguration.class})
class TarantoolTemplateViaPropertiesTest extends GenericTarantoolTemplateTest {}
