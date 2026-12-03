import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';

const requireUi = createRequire(new URL('../../tiny-platform-ui/package.json', import.meta.url));
const Ajv = requireUi('ajv');
const spec = JSON.parse(readFileSync(new URL('../../postman/specs/identity-projections.openapi.json', import.meta.url), 'utf8'));

test('roles contain unique codes of at most 50 Unicode code points', () => {
  const validate = new Ajv().compile(spec.components.schemas.AuthorizationFields.properties.roles);
  const maxLengthCode = '𠀀'.repeat(50);
  assert.equal(validate([maxLengthCode, 'Support', 'support']), true);
  for (const invalid of [[''], ['Support', 'Support'], [maxLengthCode + '𠀀']]) {
    assert.equal(validate(invalid), false);
  }
});
