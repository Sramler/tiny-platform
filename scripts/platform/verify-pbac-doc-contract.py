#!/usr/bin/env python3
"""Check PBAC document ownership, local links and known regressions (not runtime security)."""
from pathlib import Path
import re
import hashlib
import json
import sys

ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / 'docs'
TARGET = 'TINY_PLATFORM_PBAC_TARGET_DESIGN.md'
errors = []

def require(condition, message):
    if not condition:
        errors.append(message)

target = (DOCS / TARGET).read_text()
entry = (DOCS / 'TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md').read_text()
tasks = (DOCS / 'TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md').read_text()
require('最终演进目标：PBAC' in entry, '入口未确立 PBAC 目标')
require('S01–S22' in tasks and '代码 SHA' in tasks, '任务清单缺少 PBAC 场景状态与证据契约')
require('目标设计评审提案，未作为正式项目规范生效' not in target, '仓库目标仍被标记为外部提案')
require('/Users/' not in target, '目标设计包含不可移植本机路径')
require('- **当前证据**：' not in target, '目标场景不得维护第二份运行完成度；请更新任务清单及实施证据')
for prefix, count in [('D', 15), ('S', 22)]:
    for n in range(1, count + 1):
        require(bool(re.search(r'^### '+prefix+f'{n:02d}'+r'\b', target, re.M)), f'缺少 {prefix}{n:02d} 定义')

card_name = 'TINY_PLATFORM_PBAC_IMPLEMENTATION_TASK_CARDS.md'
cards = (DOCS / card_name).read_text()
require(card_name in entry and card_name in tasks, '实施卡未纳入入口与状态索引')
for n in range(1, 15):
    key = f'PBAC-{n:02d}'
    require(bool(re.search(r'^### ' + key + r'\b', cards, re.M)), f'缺少实施规格 {key}')
    require(f'**{key}**' in tasks, f'缺少状态索引 {key}')
require('不新增历史权限代码兼容' in cards, '实施卡缺少直接演进约束')
require('仅同义别名可有限期兼容' not in target, '目标恢复旧码兼容')
require('新旧同时允许只是过渡条件' not in target, '目标恢复双轨裁决')
require('### 2.5 Workforce 依赖按授权来源和场景限定' in target,
        '目标缺少 Workforce 场景级依赖边界')
require('直接角色授权和角色继承独立交付' in cards,
        'PBAC-03 未区分直接授权与人员关系派生授权')
require('未解决的现有人员派生场景仍阻断全范围切换' in cards,
        'PBAC-13 缺少未迁移存量场景的切换门禁')
require('必要 Workforce 前置实施范围正在确认' not in tasks,
        '任务清单恢复已撤销的整套 Workforce 范围确认阻塞')


files = [DOCS / TARGET, DOCS / 'TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md']
files += [p for p in DOCS.glob('*.md') if '文档治理状态：' in p.read_text()]
for p in files:
    s = p.read_text()
    require(TARGET in s or p.name == TARGET, f'{p.name}: 缺少目标入口')
    # Validate explicit relative Markdown links; ignore external URLs and code examples.
    s = re.sub(r'```.*?```', '', s, flags=re.S)
    for link in re.findall(r'\]\(([^)]+)\)', s):
        link = link.split('#', 1)[0]
        if link.startswith(('./', '../')):
            require((p.parent / link).exists(), f'{p.name}: 失效链接 {link}')

layer = (DOCS / 'TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md').read_text()
require('**无 requirement 行**：回退' not in layer, '分层文档恢复了缺记录回退')
workforce = (DOCS / 'TINY_PLATFORM_WORKFORCE_DERIVED_AUTHORIZATION.md').read_text()
require('仍缺失时 SELF/fail closed' not in workforce, '人员目标恢复了隐式 SELF')
rule = (ROOT / '.agent/src/rules/93-tiny-platform-authorization-model.rules.md').read_text()
require(TARGET in rule and '最终授权架构为 PBAC' in rule, '规则源未同步目标')
require(TARGET in (ROOT / 'AGENTS.md').read_text(), 'AGENTS 缺少目标入口')
for p in DOCS.glob('PERMISSION_REFACTOR_*.md'):
    require('历史 / 阶段记录（就地归档）' in p.read_text()[:500], f'{p.name}: 缺少历史声明')

# Main documents stay short; chronological proof belongs in topic acceptance records.
for name, limit in {
    'TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md': 100,
    'TINY_PLATFORM_AUTHORIZATION_MODEL.md': 120,
    'TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md': 180,
    'TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md': 100,
    'TINY_PLATFORM_AUTHORIZATION_NEXT_PHASE_AND_IMPROVEMENTS.md': 40,
    'TINY_PLATFORM_PBAC_IMPLEMENTATION_EVIDENCE.md': 60,
}.items():
    require(len((DOCS / name).read_text().splitlines()) <= limit,
            f'{name}: 主文超过{limit}行；过程移至专题验收，旧阶段归档')
archive = DOCS / 'history/authorization/20261102'
manifest_path = archive / 'manifest.json'
require(manifest_path.exists(), '缺少授权归档摘要清单')
if manifest_path.exists():
    try:
        manifest = json.loads(manifest_path.read_text())
        entries = manifest['documents']
        require(len(entries) == 11 and len({e['file'] for e in entries}) == 11,
                '授权归档文件清单不完整或重复')
        for entry in entries:
            name = entry['file']
            require(Path(name).name == name, '归档清单路径不是单文件名')
            if Path(name).name != name:
                continue
            old = archive / name
            require(old.exists(), f'缺少归档文件 {name}')
            if old.exists():
                require(hashlib.sha256(old.read_bytes()).hexdigest() == entry['archive_sha256'],
                        f'{name}: 历史正文摘要漂移，禁止追改原验收事实')
            require((DOCS / name).exists() and f'history/authorization/20261102/{name}' in (DOCS / name).read_text(),
                    f'{name}: 原入口未关联完整历史')
    except (ValueError, KeyError, TypeError) as failure:
        require(False, f'授权归档清单格式错误: {failure}')

if errors:
    print('\n'.join('FAIL: ' + e for e in errors))
    sys.exit(1)
print(f'PASS: {len(files)} documents; ownership, D/S definitions, relative links and known conflicts. No runtime claims.')
