import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import test from 'node:test';
import {matchesReview, reviewedReservations} from './check-idempotent-account-cutover.mjs';

const key = 'http:7|alice-before-rename|POST /orders:client-key';
const sha256 = createHash('sha256').update(key).digest('hex');
const approved = {sha256, accountId:'42', alias:'alice-before-rename', tenantId:'7'};
const config = (entry,aliases) => ({
  tiny:{idempotent:{'legacy-actor-aliases':aliases}},
  idempotentCutover:{reviewedKeys:[entry]},
});

test('only the reviewed key reachable through its deployed actor alias is covered', () => {
  const reviews = reviewedReservations(config(approved,{'42':['alice-before-rename']}));
  assert.equal(matchesReview(key,reviews),true);
  assert.equal(matchesReview(key.replace('client-key','another-key'),reviews),false);
  assert.equal(matchesReview(key,reviewedReservations({})),false);
  assert.throws(() => reviewedReservations(config(approved,{'17':['alice-before-rename']})));
  const wrongTenant = reviewedReservations(config({...approved,tenantId:null},{'42':['alice-before-rename']}));
  assert.equal(matchesReview(key,wrongTenant),false);
});

test('numeric actor spellings still require an explicit receipt; invalid account IDs cannot be reviewed', () => {
  const numericKey = 'http:42|POST /orders:client-key';
  const entry = {accountId:'42',alias:'42',tenantId:null,sha256:createHash('sha256').update(numericKey).digest('hex')};
  assert.equal(matchesReview(numericKey,reviewedReservations(config(entry,{}))),true);
  assert.equal(matchesReview(numericKey,reviewedReservations({})),false);
  assert.throws(() => reviewedReservations(config({...entry,accountId:'9223372036854775808'},{})));
});
