/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data33.integration.crud;

import org.springframework.boot.test.context.SpringBootTest;

import io.tarantool.spring.data33.integration.crud.CrudConfigurations.JavaConfigConfiguration;

@SpringBootTest(classes = {JavaConfigConfiguration.class})
class TarantoolTemplateViaJavaConfigTest extends GenericTarantoolTemplateTest {}
