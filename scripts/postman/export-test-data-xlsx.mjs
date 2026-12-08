// This function runs inside the Postman sandbox. Sheet rows are decoded in order so a
// 100,001-row export does not need a second, fully parsed copy of the worksheet in memory.
export async function verifyExportWorkbook(run) {
  pm.response.to.have.status(200);
  pm.expect(pm.response.headers.get('Content-Type')).to.match(/^application\/vnd\.openxmlformats-officedocument\.spreadsheetml\.sheet(?:;|$)/i);
  pm.expect(pm.response.headers.get('Content-Disposition')).to.match(/^attachment\s*;.*filename/i);
  const bytes = pm.response.stream;
  const u16 = i => bytes[i] + bytes[i+1] * 256;
  const u32 = i => u16(i) + u16(i+2) * 65536;
  const u64 = i => u32(i) + u32(i+4) * 4294967296;

  pm.expect(bytes.length).to.be.greaterThan(22);
  pm.expect(pm.response.headers.get('Content-Length')).to.eql(String(bytes.length));
  pm.expect(u32(0)).to.eql(0x04034b50);
  let end = bytes.length - 22;
  const minimum = Math.max(0, end - 65535);
  while (end >= minimum && (u32(end) !== 0x06054b50 || end + 22 + u16(end+20) !== bytes.length)) --end;
  if (end < minimum) throw new Error('缺少完整 ZIP 文件尾');

  const parts = new Map();
  let offset = u32(end+16);
  const directoryEnd = offset + u32(end+12);
  if (directoryEnd > end) throw new Error('ZIP 中央目录超出文件');
  for (let i = 0; i < u16(end+10); ++i) {
    if (u32(offset) !== 0x02014b50) throw new Error('损坏的 ZIP 中央目录项');
    const nameEnd = offset + 46 + u16(offset+28);
    const extraEnd = nameEnd + u16(offset+30);
    const name = new TextDecoder().decode(bytes.slice(offset+46,nameEnd));
    let size = u32(offset+24), compressed = u32(offset+20), local = u32(offset+42);
    for (let extra = nameEnd; extra + 4 <= extraEnd; extra += 4 + u16(extra+2)) {
      if (u16(extra) !== 1) continue;
      // POI may write ZIP64 even when the file fits in 32 bits.
      let field = extra + 4;
      if (size === 0xffffffff) { size = u64(field); field += 8; }
      if (compressed === 0xffffffff) { compressed = u64(field); field += 8; }
      if (local === 0xffffffff) local = u64(field);
      break;
    }
    if (u32(local) !== 0x04034b50) throw new Error('损坏的 ZIP 本地文件头');
    const start = local + 30 + u16(local+26) + u16(local+28);
    if (start + compressed > bytes.length) throw new Error('ZIP 成员超出文件');
    parts.set(name,{start,compressed,method:u16(offset+10)});
    offset = extraEnd + u16(offset+32);
  }
  if (offset !== directoryEnd) throw new Error('ZIP 中央目录长度不匹配');
  for (const name of ['[Content_Types].xml','xl/workbook.xml','xl/worksheets/sheet1.xml']) {
    if (!parts.has(name)) throw new Error('缺少 XLSX 成员 ' + name);
  }
  const sheetCount = Array.from(parts.keys()).filter(name => /^xl\/worksheets\/sheet\d+\.xml$/.test(name)).length;
  if (sheetCount !== 1) throw new Error('预期一个工作表');

  async function elements(part, tag, visit) {
    const entry = parts.get(part);
    const content = new Uint8Array(bytes.slice(entry.start,entry.start + entry.compressed));
    let stream = new ReadableStream({start(controller) { controller.enqueue(content); controller.close(); }});
    if (entry.method === 8) stream = stream.pipeThrough(new DecompressionStream('deflate-raw'));
    else if (entry.method !== 0) throw new Error('不支持的 ZIP 压缩方法');
    const reader = stream.getReader(), decoder = new TextDecoder();
    let pending = '';
    const open = '<' + tag, close = '</' + tag + '>';
    while (true) {
      const {done,value} = await reader.read();
      pending += done ? decoder.decode() : decoder.decode(value,{stream:true});
      let scanned = 0;
      while (true) {
        const start = pending.indexOf(open,scanned);
        if (start < 0) { pending = pending.slice(Math.max(scanned,pending.length-open.length)); break; }
        const delimiter = pending[start+open.length];
        if (delimiter === undefined) { pending = pending.slice(start); break; }
        if (delimiter !== '>' && delimiter !== '/' && !/\s/.test(delimiter)) { scanned = start+open.length; continue; }
        const head = pending.indexOf('>',start+open.length);
        if (head < 0) { pending = pending.slice(start); break; }
        const stop = pending[head-1] === '/' ? head+1 : pending.indexOf(close,head+1);
        if (stop < 0) { pending = pending.slice(start); break; }
        scanned = stop === head+1 && pending[head-1] === '/' ? stop : stop+close.length;
        visit(pending.slice(start,scanned));
      }
      if (done) break;
    }
    if (pending.startsWith(open)) throw new Error('工作表 XML 元素未完整结束');
  }

  function unescapeText(text) {
    return text.replace(/&(amp|lt|gt|apos|quot|#\d+|#x[0-9a-f]+);/gi, (_,entity) => {
      if (entity[0] === '#') return String.fromCodePoint(entity[1].toLowerCase() === 'x'
        ? parseInt(entity.slice(2),16) : Number(entity.slice(1)));
      return {amp:'&',lt:'<',gt:'>',apos:"'",quot:'"'}[entity];
    });
  }
  function texts(xml) {
    return Array.from(xml.matchAll(/<t(?:\s[^>]*)?>([\s\S]*?)<\/t>/g), m => unescapeText(m[1])).join('');
  }
  const shared = [];
  if (parts.has('xl/sharedStrings.xml')) await elements('xl/sharedStrings.xml','si',xml => shared.push(texts(xml)));
  const documentLabels = {OPEN:'开立', PENDING_REVIEW:'待审核', APPROVED:'已审核', RETURNED:'退回'};
  const documentLabel = documentLabels[run.filters.documentStatus];
  const allowedColumns = documentLabel ? ['A','B','C','D'] : ['A','B','C'];
  const seen = new Set(), sample = new Map(run.sample.map(row => [row.id,row]));
  const snapshotRows = run.verifyAll ? [] : null;
  let rows = 0;
  await elements('xl/worksheets/sheet1.xml','row',xml => {
    const cells = {};
    for (const match of xml.matchAll(/<c\b([^>]*?)(?:\/>|>([\s\S]*?)<\/c>)/g)) {
      const column = /\br="([A-Z]+)\d+"/.exec(match[1])?.[1];
      if (!allowedColumns.includes(column) || Object.hasOwn(cells,column)) {
        throw new Error('XLSX 含未选择或重复的列');
      }
      const type = /\bt="([^"]+)"/.exec(match[1])?.[1];
      const cell = match[2] || '';
      if (snapshotRows && /<f(?:\s|\/?>)/.test(cell)) throw new Error('导出值单元格中出现公式');
      const value = /<v(?:\s[^>]*)?>([\s\S]*?)<\/v>/.exec(cell)?.[1] ?? '';
      if (type === 's' && (!/^\d+$/.test(value) || Number(value) >= shared.length)) {
        throw new Error('XLSX 含无效的共享字符串索引');
      }
      cells[column] = type === 's' ? shared[Number(value)] : type === 'inlineStr' ? texts(cell) : unescapeText(value);
    }
    if (rows++ === 0) {
      if (cells.A !== 'ID' || cells.B !== '产品编码' || cells.C !== '状态' || (documentLabel && cells.D !== '单据状态')) throw new Error('XLSX 表头不匹配');
      return;
    }
    const id = cells.A, product = cells.B ?? '', status = cells.C ?? '';
    if (!/^[1-9][0-9]*$/.test(id) || seen.has(id)) throw new Error('XLSX 含重复或无效记录 ID');
    seen.add(id);
    if (documentLabel && cells.D !== documentLabel) throw new Error('XLSX 单据状态不符合筛选');
    if (snapshotRows) {
      if (!Object.hasOwn(cells, 'B') || !Object.hasOwn(cells, 'C')) throw new Error('XLSX 缺少所选字段的单元格');
      snapshotRows.push([id, product, status]);
    }
    if ((run.filters.productCode && product !== run.filters.productCode) ||
        (run.filters.status && status !== run.filters.status)) throw new Error('XLSX 含不符合已应用筛选的记录');
    const expected = sample.get(id);
    if (expected && (product !== expected.productCode || status !== expected.status)) {
      throw new Error('XLSX 记录与提交前列表快照不一致');
    }
  });
  pm.expect(rows-1, 'XLSX 实际数据行数').to.eql(run.expectedRows);
  if (run.expectedDocumentId) {
    pm.expect([...seen]).to.eql([run.expectedDocumentId]);
    pm.expect(seen.has(run.excludedDocumentId)).to.eql(false);
  }
  for (const id of sample.keys()) if (!seen.has(id)) throw new Error('XLSX 缺少列表样本中的记录');
  if (snapshotRows) {
    // IDs are decimal strings. Retain all 64 bits and canonicalize independently of workbook order.
    snapshotRows.sort(([left], [right]) => left.length - right.length || (left < right ? -1 : left > right ? 1 : 0));
    const jsonLines = snapshotRows.map(row => JSON.stringify(row) + '\n').join('');
    async function sha256(data) {
      const digest = await crypto.subtle.digest('SHA-256', data);
      return Array.from(new Uint8Array(digest), n => n.toString(16).padStart(2, '0')).join('');
    }
    const valuesSha256 = await sha256(new TextEncoder().encode(jsonLines));
    pm.expect(valuesSha256, '全部 ID、产品编码、状态与独立快照一致').to.eql(run.expectedValuesSha256);
    run.workbookEvidence = {
      rows: snapshotRows.length, cells: snapshotRows.length * 3, bytes: bytes.length,
      valuesSha256, fileSha256: await sha256(new Uint8Array(bytes)),
      mode: run.mode, commandId: run.command, taskId: run.task ?? null,
    };
    console.info('XLSX 全量校验通过', JSON.stringify(run.workbookEvidence));
  }
}
