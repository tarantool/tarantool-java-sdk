/*
 * Copyright © 2026, Tarantool AUTHORS
 * SPDX-License-Identifier: BSD-2-Clause
 */

package io.tarantool.spring.data33.utils.core;

import org.springframework.data.repository.ListCrudRepository;

import io.tarantool.spring.data.utils.GenericListRepositoryMethods;
import io.tarantool.spring.data33.utils.entity.ComplexPerson;
import io.tarantool.spring.data33.utils.entity.CompositePersonKey;

public interface ComplexPersonListRepository
    extends ListCrudRepository<ComplexPerson, CompositePersonKey>,
        GenericListRepositoryMethods<ComplexPerson, CompositePersonKey> {}
