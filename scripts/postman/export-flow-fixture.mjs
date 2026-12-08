/**
 * Ephemeral real-link fixtures for the Postman export threshold flow.
 *
 * Export `exportFlowFixtureRuntime` to a Postman sandbox with Function#toString;
 * it is deliberately self-contained and reads no pm/environment/global storage.
 * The request adapter must send same-origin requests through the active cookie jar
 * and pass supplied headers and JSON bodies unchanged.
 */
export async function exportFlowFixtureRuntime(action, args) {
  const fail = message => { throw new Error('Export flow fixture: ' + message); };
  const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
  const positive = value => typeof value === 'string' && /^[1-9][0-9]*$/.test(value);
  const digest = value => typeof value === 'string' && /^[0-9a-f]{64}$/.test(value);
  const nowMs = () => {
    const value = typeof args.now === 'function' ? args.now() : Date.now();
    return value instanceof Date ? value.getTime() : value;
  };
  const asCount = value => {
    if (typeof value === 'string' && /^(0|[1-9][0-9]*)$/.test(value)) value = Number(value);
    return Number.isSafeInteger(value) ? value : NaN;
  };
  const readBody = response => {
    if (!response || !Number.isInteger(response.status)) fail('request adapter must return {status, body}');
    let body = response.body;
    if (typeof body === 'string') {
      try { body = JSON.parse(body); } catch { fail('server returned a non-JSON response'); }
    }
    return body;
  };
  const checked = async (method, path, body, acceptedStatuses) => {
    const response = await args.request({
      method,
      url: args.baseUrl.replace(/\/$/, '') + path,
      headers: body === undefined ? { Accept: 'application/json' } : { Accept: 'application/json' },
      ...(body === undefined ? {} : { body })
    });
    const value = readBody(response);
    if (!acceptedStatuses.includes(response.status)) return { status: response.status, body: value };
    return { status: response.status, body: value };
  };
  const validateTarget = () => {
    if (!args || typeof args !== 'object' || typeof args.request !== 'function') fail('request adapter is required');
    if (args.environmentName !== 'tiny-platform dev' || args.allowWrites !== true) fail('writes require tiny-platform dev and allowWrites=true');
    let parsed;
    try { parsed = new URL(args.baseUrl); } catch { fail('invalid baseUrl'); }
    if (parsed.protocol !== 'http:' || !['127.0.0.1', 'localhost', '[::1]'].includes(parsed.hostname)
        || parsed.username || parsed.password || parsed.search || parsed.hash || parsed.pathname !== '/') {
      fail('only a bare loopback HTTP dev baseUrl is allowed');
    }
    if (args.scopeType !== 'PLATFORM' || args.scopeId != null) fail('fixture operations require PLATFORM scope');
    if (!positive(String(args.actorId ?? ''))) fail('actorId must be a positive string');
  };
  const assertPlatformSession = async () => {
    const current = await checked('GET', '/sys/users/current', undefined, [200]);
    if (current.status !== 200 || !current.body || typeof current.body !== 'object') fail('cannot verify the current platform session');
    const actor = current.body.userId ?? current.body.id;
    if (String(actor) !== String(args.actorId) || current.body.activeScopeType !== 'PLATFORM' || current.body.activeScopeId != null) {
      fail('current session actor or scope changed; no further writes were sent');
    }
  };
  const post = async (path, body) => {
    await assertPlatformSession();
    const csrfResponse = await checked('GET', '/csrf', undefined, [200]);
    if (csrfResponse.status !== 200 || !csrfResponse.body || typeof csrfResponse.body.headerName !== 'string'
        || !/^[A-Za-z][A-Za-z0-9-]{0,63}$/.test(csrfResponse.body.headerName)
        || typeof csrfResponse.body.token !== 'string' || !csrfResponse.body.token) fail('could not obtain a same-origin CSRF token');
    const response = await args.request({
      method: 'POST',
      url: args.baseUrl.replace(/\/$/, '') + path,
      headers: { Accept: 'application/json', 'Content-Type': 'application/json', [csrfResponse.body.headerName]: csrfResponse.body.token },
      body
    });
    const value = readBody(response);
    return { status: response.status, body: value };
  };
  const expectStatus = (response, expected, stage) => {
    if (response.status !== expected) fail(stage + ' failed with HTTP ' + response.status);
    if (!response.body || typeof response.body !== 'object') fail(stage + ' returned an invalid JSON body');
    return response.body;
  };
  const validatePlan = (plan, commandId, rowCount) => {
    if (!plan || plan.commandId !== commandId || plan.productCode !== 'DEMO-' + commandId
        || !uuidPattern.test(plan.jobId ?? '') || asCount(plan.expectedRows) !== rowCount
        || !positive(plan.firstRowId) || !positive(plan.lastRowId)
        || BigInt(plan.lastRowId) - BigInt(plan.firstRowId) + 1n !== BigInt(rowCount)
        || !digest(plan.inputHash) || !digest(plan.definitionHash)) fail('server generation plan differs from this fixture');
    return {
      commandId,
      jobId: plan.jobId,
      productCode: plan.productCode,
      rowCount,
      firstRowId: plan.firstRowId,
      lastRowId: plan.lastRowId
    };
  };
  const validatePrepared = (prepared, commandId, fixture) => {
    if (!prepared || prepared.commandId !== commandId || prepared.verb !== 'generate'
        || !uuidPattern.test(prepared.previewId ?? '') || !digest(prepared.inputHash)
        || !digest(prepared.sourceHash) || !/^[1-9][0-9]*$/.test(prepared.releaseEpoch ?? '')) fail('generation preparation did not match this command');
    validatePlan(prepared.generationPlan, commandId, fixture.rowCount);
    if (prepared.generationPlan.jobId !== fixture.jobId || prepared.generationPlan.firstRowId !== fixture.firstRowId
        || prepared.generationPlan.lastRowId !== fixture.lastRowId || prepared.generationPlan.productCode !== fixture.productCode) {
      fail('generation preparation changed the reserved row range');
    }
    const expiry = Date.parse(prepared.expiresAt);
    if (!Number.isFinite(expiry) || expiry <= nowMs()) fail('generation preparation has expired');
  };
  const readGeneration = async fixture => {
    const response = await checked('GET', '/demo/export-usage/generate/' + fixture.jobId, undefined, [200]);
    const body = expectStatus(response, 200, 'generation status read');
    if (body.jobId !== fixture.jobId || asCount(body.expectedRows) !== fixture.rowCount
        || !['PENDING', 'RUNNING', 'PUBLISHED', 'FAILED', 'EXPIRED'].includes(body.status)) fail('generation status does not match this fixture');
    const staged = asCount(body.stagedRows);
    if (!Number.isSafeInteger(staged) || staged < 0 || staged > fixture.rowCount
        || body.status === 'PUBLISHED' && staged !== fixture.rowCount) fail('generation progress does not match this fixture');
    return body;
  };
  const pause = args.pause ?? (milliseconds => new Promise(resolve => setTimeout(resolve, milliseconds)));
  const pollGeneration = async (fixture, maxPolls = 120) => {
    for (let attempt = 0; attempt < maxPolls; attempt++) {
      const current = await readGeneration(fixture);
      if (current.status === 'PUBLISHED') return current;
      if (current.status === 'FAILED' || current.status === 'EXPIRED') fail('generation ended as ' + current.status + '; use cleanup with the original commandId');
      await pause(1000);
    }
    fail('generation did not publish within the bounded polling window');
  };
  const listOwnedRows = async fixture => {
    const all = [];
    let total = null;
    for (let page = 0; page < 2; page++) {
      const query = '?page=' + page + '&size=100&productCode=' + encodeURIComponent(fixture.productCode);
      const response = await checked('GET', '/demo/export-usage' + query, undefined, [200]);
      const body = expectStatus(response, 200, 'owned fixture row read');
      const count = asCount(body.total);
      if (!Number.isSafeInteger(count) || count > fixture.rowCount || !Array.isArray(body.rows)) fail('owned fixture row count is outside its reserved generation');
      if (total == null) total = count;
      if (count !== total) fail('fixture row count changed while it was being read');
      const expectedPageSize = Math.max(0, Math.min(100, count - page * 100));
      if (body.rows.length !== expectedPageSize) fail('fixture row page is incomplete');
      all.push(...body.rows);
      if ((page + 1) * 100 >= count) break;
    }
    if (all.length !== total) fail('fixture row listing did not cover the complete result');
    const seen = new Set();
    for (const row of all) {
      if (!row || !positive(row.id) || !positive(row.revision) || seen.has(row.id)
          || BigInt(row.id) < BigInt(fixture.firstRowId) || BigInt(row.id) > BigInt(fixture.lastRowId)
          || row.recordTenantId != null
          || !row.definition || row.definition.productCode !== fixture.productCode || row.definition.status !== 'OK') {
        fail('a listed row is outside the exact PLATFORM generation range');
      }
      seen.add(row.id);
    }
    return all.sort((left, right) => BigInt(left.id) < BigInt(right.id) ? -1 : 1);
  };
  const clearCommandId = (commandId, batchIndex) => {
    const source = commandId + ':export-flow-clear:' + batchIndex;
    const seeds = [2166136261, 2246822519, 3266489917, 668265263];
    const primes = [16777619, 3266489917, 668265263, 374761393];
    for (let index = 0; index < source.length; index++) {
      const code = source.charCodeAt(index);
      for (let lane = 0; lane < 4; lane++) seeds[lane] = Math.imul(seeds[lane] ^ (code + lane * 37), primes[lane]) >>> 0;
    }
    let hex = seeds.map(value => value.toString(16).padStart(8, '0')).join('');
    hex = hex.slice(0, 12) + '4' + hex.slice(13, 16) + ((parseInt(hex[16], 16) & 3) | 8).toString(16) + hex.slice(17);
    return hex.slice(0, 8) + '-' + hex.slice(8, 12) + '-' + hex.slice(12, 16) + '-' + hex.slice(16, 20) + '-' + hex.slice(20);
  };
  const clearRows = async (fixture, rows) => {
    const batches = new Map();
    for (const row of rows) {
      const batchIndex = Number((BigInt(row.id) - BigInt(fixture.firstRowId)) / 64n);
      if (!batches.has(batchIndex)) batches.set(batchIndex, []);
      batches.get(batchIndex).push(row);
    }
    for (let index = 0; index < Math.ceil(fixture.rowCount / 64); index++) {
      const expected = Math.min(64, fixture.rowCount - index * 64);
      const actual = batches.get(index)?.length ?? 0;
      if (actual !== 0 && actual !== expected) fail('a clear batch is partially present; refusing to change its immutable target set');
    }
    for (const batchIndex of [...batches.keys()].sort((a, b) => a - b)) {
      const batch = batches.get(batchIndex);
      if (batch.length < 1 || batch.length > 64) fail('clear batch exceeds the server limit');
      const commandId = clearCommandId(fixture.commandId, batchIndex);
      const input = { targets: batch.map(row => ({ id: row.id, revision: row.revision })) };
      const preparedResponse = await post('/demo/export-usage/prepare/bulk-delete', {
        commandId, input, expectedActorId: String(args.actorId), expectedScopeType: 'PLATFORM', expectedScopeId: null
      });
      const prepared = expectStatus(preparedResponse, 200, 'clear preparation');
      if (prepared.commandId !== commandId || prepared.verb !== 'bulk-delete' || !uuidPattern.test(prepared.previewId ?? '')
          || !digest(prepared.inputHash) || !digest(prepared.sourceHash) || !/^[1-9][0-9]*$/.test(prepared.releaseEpoch ?? '')) {
        fail('clear preparation did not match the exact row batch');
      }
      const committedResponse = await post('/demo/export-usage/commit/bulk-delete', { commandId, previewId: prepared.previewId });
      const committed = expectStatus(committedResponse, 200, 'clear commit');
      const receipt = committed.mutation;
      const expectedIds = batch.map(row => row.id).sort((left, right) => BigInt(left) < BigInt(right) ? -1 : 1);
      if (committed.generation != null || !receipt || receipt.commandId !== commandId
          || !Array.isArray(receipt.affectedIds) || receipt.affectedIds.length !== expectedIds.length
          || [...receipt.affectedIds].sort((left, right) => BigInt(left) < BigInt(right) ? -1 : 1).some((id, index) => id !== expectedIds[index])) {
        fail('clear receipt does not match the exact row batch');
      }
    }
  };
  const finalCount = async fixture => {
    const rows = await listOwnedRows(fixture);
    return rows.length;
  };

  validateTarget();
  await assertPlatformSession();

  if (action === 'create') {
    if (![100, 101].includes(args.rowCount)) fail('rowCount must be exactly 100 or 101');
    if (!uuidPattern.test(args.commandId ?? '')) fail('a stable lowercase commandId is required');
    const expiryMs = Date.parse(args.expiresAt);
    if (!Number.isFinite(expiryMs) || expiryMs <= nowMs() || expiryMs > nowMs() + 15 * 60 * 1000) {
      fail('expiresAt must be the caller-owned future deadline, no more than 15 minutes away');
    }
    const firstDate = args.firstDate;
    const dateMs = typeof firstDate === 'string' ? Date.parse(firstDate + 'T00:00:00Z') : NaN;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(firstDate ?? '') || !Number.isFinite(dateMs)
        || new Date(dateMs).toISOString().slice(0, 10) !== firstDate) fail('firstDate must be a stable YYYY-MM-DD value');
    const fixtureInput = { firstDate, days: 1, rowsPerDay: args.rowCount, targetRows: args.rowCount, clearExisting: false };
    const reservationPath = '/demo/export-usage/reserve/generate/' + args.commandId;
    let reservationResponse = await checked('GET', reservationPath, undefined, [200]);
    if (reservationResponse.status === 403 || reservationResponse.status === 404) {
      reservationResponse = await post('/demo/export-usage/reserve/generate', {
        commandId: args.commandId, input: fixtureInput, expiresAt: new Date(expiryMs).toISOString(),
        expectedActorId: String(args.actorId), expectedScopeType: 'PLATFORM', expectedScopeId: null
      });
      expectStatus(reservationResponse, 200, 'generation reservation');
    } else expectStatus(reservationResponse, 200, 'generation reservation read');
    const reservation = reservationResponse.body;
    if (!['RESERVED', 'SUBMITTED'].includes(reservation.status)) fail('generation reservation is not active');
    const fixture = validatePlan(reservation.plan, args.commandId, args.rowCount);
    if (!Number.isFinite(Date.parse(reservation.expiresAt)) || Date.parse(reservation.expiresAt) !== expiryMs) {
      fail('reservation expiry differs from the caller-owned command deadline');
    }
    fixture.expiresAt = reservation.expiresAt;
    fixture.firstDate = firstDate;
    if (reservation.status === 'SUBMITTED') {
      await pollGeneration(fixture);
      return fixture;
    }
    let prepared = reservation.preparation ?? null;
    if (prepared) validatePrepared(prepared, args.commandId, fixture);
    else {
      const preparedResponse = await post('/demo/export-usage/prepare/generate', {
        commandId: args.commandId, input: fixtureInput, expectedActorId: String(args.actorId),
        expectedScopeType: 'PLATFORM', expectedScopeId: null
      });
      prepared = expectStatus(preparedResponse, 200, 'generation preparation');
      validatePrepared(prepared, args.commandId, fixture);
    }
    if (Date.parse(prepared.expiresAt) <= nowMs()) fail('generation preparation expired before commit');
    const committedResponse = await post('/demo/export-usage/commit/generate', {
      commandId: args.commandId, previewId: prepared.previewId
    });
    if (committedResponse.status !== 202) fail('generation commit failed with HTTP ' + committedResponse.status);
    if (!committedResponse.body || !committedResponse.body.generation) fail('generation commit returned no generation receipt');
    await pollGeneration(fixture);
    return fixture;
  }

  if (action === 'cleanup') {
    const supplied = args.fixture ?? {};
    const commandId = supplied.commandId ?? args.commandId;
    const rowCount = supplied.rowCount ?? args.rowCount;
    if (!uuidPattern.test(commandId ?? '') || ![100, 101].includes(rowCount)) fail('cleanup requires the original commandId and rowCount');
    const productCode = 'DEMO-' + commandId;
    if (supplied.productCode != null && supplied.productCode !== productCode) fail('fixture productCode is not owned by its commandId');
    const reservationResult = await checked('GET', '/demo/export-usage/reserve/generate/' + commandId, undefined, [200]);
    let fixture;
    let generationStatus = null;
    if (reservationResult.status === 200) {
      const reservation = reservationResult.body;
      fixture = validatePlan(reservation?.plan, commandId, rowCount);
      if (fixture.productCode !== productCode) fail('server reservation is not owned by this commandId');
      if (supplied.jobId != null && supplied.jobId !== fixture.jobId
          || supplied.firstRowId != null && supplied.firstRowId !== fixture.firstRowId
          || supplied.lastRowId != null && supplied.lastRowId !== fixture.lastRowId) fail('cleanup fixture range differs from the server plan');
      if (reservation.status === 'RESERVED' || reservation.status === 'EXPIRED') {
        const cancelledResponse = await post('/demo/export-usage/reservations/generate/' + fixture.jobId + '/cancel', {
          commandId, expectedActorId: String(args.actorId), expectedScopeType: 'PLATFORM', expectedScopeId: null
        });
        const cancelled = expectStatus(cancelledResponse, 200, 'reservation cancellation');
        if (cancelled.status !== 'CANCELLED' || cancelled.plan?.jobId !== fixture.jobId
            || cancelled.plan?.commandId !== commandId) fail('reservation cancellation did not match the owned generation');
      } else if (reservation.status === 'SUBMITTED') {
        generationStatus = await readGeneration(fixture);
        let polls = 0;
        while (generationStatus.status === 'PENDING' || generationStatus.status === 'RUNNING') {
          if (++polls > 120) fail('submitted generation is still active; retry cleanup later');
          await pause(1000);
          generationStatus = await readGeneration(fixture);
        }
        if (generationStatus.status === 'FAILED' || generationStatus.status === 'EXPIRED') {
          let privateRemaining = asCount(generationStatus.privateRowsRemaining);
          if (!Number.isSafeInteger(privateRemaining) || privateRemaining < 0) fail('failed generation cleanup count is missing');
          while (privateRemaining > 0) {
            if (++polls > 120) fail('failed generation rows are awaiting the server cleanup worker');
            await pause(1000);
            generationStatus = await readGeneration(fixture);
            privateRemaining = asCount(generationStatus.privateRowsRemaining);
            if (!Number.isSafeInteger(privateRemaining) || privateRemaining < 0) fail('failed generation cleanup count is missing');
          }
        }
        if (!['PUBLISHED', 'FAILED', 'EXPIRED'].includes(generationStatus.status)) fail('generation cannot be safely cleaned in its current state');
      } else if (reservation.status !== 'CANCELLED') fail('reservation is not in a cleanable state');
    } else if (![403, 404].includes(reservationResult.status)) {
      fail('generation ownership lookup failed with HTTP ' + reservationResult.status);
    }

    if (fixture) {
      const rows = await listOwnedRows(fixture);
      const deletedRows = rows.length;
      await clearRows(fixture, rows);
      const remainingRows = await finalCount(fixture);
      if (remainingRows !== 0) fail('fixture still has ' + remainingRows + ' visible rows after cleanup');
      return { commandId, productCode, deletedRows, remainingRows, generationStatus: generationStatus?.status ?? null };
    } else {
      const candidate = { commandId, jobId: supplied.jobId, productCode, rowCount, firstRowId: supplied.firstRowId, lastRowId: supplied.lastRowId };
      if (candidate.jobId && positive(candidate.firstRowId) && positive(candidate.lastRowId)) {
        if (BigInt(candidate.lastRowId) - BigInt(candidate.firstRowId) + 1n !== BigInt(rowCount)) fail('unverified cleanup range is invalid');
        const remainingRows = await finalCount(candidate);
        if (remainingRows !== 0) fail('rows exist without a verified server generation plan; refusing to delete');
      } else {
        const response = await checked('GET', '/demo/export-usage?page=0&size=100&productCode=' + encodeURIComponent(productCode), undefined, [200]);
        const body = expectStatus(response, 200, 'unreserved fixture count read');
        if (asCount(body.total) !== 0 || !Array.isArray(body.rows) || body.rows.length !== 0) fail('rows exist without a verified server generation plan; refusing to delete');
      }
    }
    return { commandId, productCode, deletedRows: 0, remainingRows: 0, generationStatus: generationStatus?.status ?? null };
  }
  fail('action must be create or cleanup');
}

export async function createExportFlowFixture(args) {
  return exportFlowFixtureRuntime('create', args);
}

export async function cleanupExportFlowFixture(args) {
  return exportFlowFixtureRuntime('cleanup', args);
}
