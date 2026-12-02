/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data31.utils.core;

import org.springframework.data.repository.PagingAndSortingRepository;

import io.tarantool.spring.data.utils.GenericRepositoryMethods;
import io.tarantool.spring.data31.utils.entity.Person;

public interface PersonRepository
    extends PagingAndSortingRepository<Person, Integer>,
        GenericRepositoryMethods<Person, Integer>,
        GenericPaginationMethods<Person, Integer> {}
