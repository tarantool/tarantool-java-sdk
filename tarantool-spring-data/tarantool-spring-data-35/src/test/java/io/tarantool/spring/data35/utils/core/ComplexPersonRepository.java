/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data35.utils.core;

import org.springframework.data.repository.PagingAndSortingRepository;

import io.tarantool.spring.data.utils.GenericRepositoryMethods;
import io.tarantool.spring.data35.utils.entity.ComplexPerson;
import io.tarantool.spring.data35.utils.entity.CompositePersonKey;

public interface ComplexPersonRepository
    extends PagingAndSortingRepository<ComplexPerson, CompositePersonKey>,
        GenericRepositoryMethods<ComplexPerson, CompositePersonKey>,
        GenericPaginationMethods<ComplexPerson, CompositePersonKey> {}
