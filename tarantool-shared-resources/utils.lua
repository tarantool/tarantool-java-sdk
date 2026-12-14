------------------------------------------------------------------------------
-- UTILS
------------------------------------------------------------------------------
local tarantool = require('tarantool')

local M = {}

function M.get_version()
    local version = unpack(tarantool.version:split('-'))
    return version
end

function M.create_kv_space(name)
    local space = box.schema.space.create(name, {
        if_not_exists = true,
        format = {
            { 'id', type = 'string' },
            { 'value', type = 'string', is_nullable = true }
        }
    })
    space:create_index('pk', { parts = { 'id' } })
end

function M.create_complex_space(name)
    local space = box.schema.space.create(name, {
        if_not_exists = true,
        format = {
            { 'id', type = 'number' },
            { 'is_married', type = 'boolean', is_nullable = true },
            { 'name', type = 'string' }
        }
    })
    space:create_index('pk', { parts = { 'id' } })
end

function M.create_sql_space(name)
  local seq = box.schema.sequence.create('test_' .. name .. '_seq', { if_not_exists = true })

  local space = box.schema.space.create(name, {
      if_not_exists = true,
      format = {
          { name = 'id',    type = 'integer', is_nullable = false },
          { name = 'name',  type = 'string',  is_nullable = false, collation = 'unicode_ci' },
          { name = 'score', type = 'double',  is_nullable = true }
      }
  })
  space:create_index('primary', {
      if_not_exists = true,
      parts = { 'id' },
      sequence = 'test_' .. name .. '_seq'
  })
end

function M.fail()
    error('Fail!')
end

return M
