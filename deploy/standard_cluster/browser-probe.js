// 由已真实登录的浏览器执行此表达式；不创建/输出 Cookie，也不自动重试请求。
// HTTP 状态与 JSON 解析分开记录，避免把 Envoy 503 文本误记成网络超时。
async () => {
  if (window.failoverProbe?.running) throw new Error('Probe already running');
  const initial = await fetch('/sys/users/current', {headers: {Accept: 'application/json'}});
  if (initial.status !== 200) throw new Error('Real login required');
  const identity = await initial.json();
  const probe = window.failoverProbe = {
    running: true, expectedId: identity.id, rows: [], started: Date.now(), active: 2,
  };
  const lane = async laneId => {
    try {
      while (probe.running && Date.now() - probe.started < 180000) {
        const row = {lane: laneId, start: Date.now(), status: null, id: null, error: null};
        try {
          const r = await fetch('/sys/users/current', {
            headers: {Accept: 'application/json'}, cache: 'no-store',
            signal: AbortSignal.timeout(15000),
          });
          row.status = r.status;
          const text = await r.text();
          if (r.status === 200) {
            try { row.id = JSON.parse(text).id; }
            catch { row.error = 'invalid_json_on_200'; }
          }
          // 错误响应内容不落盘，避免意外保存敏感信息。
        } catch (e) { row.error = e.name; }
        row.end = Date.now();
        row.ms = row.end - row.start;
        probe.rows.push(row);
        await new Promise(resolve => setTimeout(resolve, 500));
      }
    } finally { probe.active--; }
  };
  lane(0); lane(1);
  return {started: probe.started, expectedId: probe.expectedId, lanes: 2};
}
