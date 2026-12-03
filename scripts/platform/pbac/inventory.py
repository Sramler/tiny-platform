#!/usr/bin/env python3
"""Source evidence inventory, not a Java parser or proof of runtime PEP coverage.

Emits every source annotation occurrence requiring migration review. Comments can be
included; inherited/composed mappings and programmatic registration need runtime MVC
inventory. Never infers an action from a URL or grants access from this output.
"""
import argparse
import hashlib
import json
import re
import os
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
PATTERN = re.compile(r'@(PreAuthorize|DataScope|Scheduled|KafkaListener|RabbitListener|JmsListener|'
                     r'GetMapping|PostMapping|PutMapping|DeleteMapping|PatchMapping|RequestMapping)\b')


def source_files(root):
    for path in sorted(root.rglob('*.java')):
        relative = path.relative_to(root)
        if (relative.parts[0].startswith('tiny-') and not path.is_symlink()
                and not any(part in {'target', 'node_modules', '.git', 'build'} for part in relative.parts)
                and '/src/main/java/' in '/' + relative.as_posix()):
            yield path


def binding(path):
    return {'path': str(path.resolve()), 'sha256': hashlib.sha256(path.read_bytes()).hexdigest()}


def contract_references(root, actions):
    """Link the existing target contract, without treating target prose as acceptance.

    Only exact backtick action names bind an action-specific section. Prefixes,
    slash shorthand and module guesses are intentionally not expanded.
    """
    path = root / 'docs/TINY_PLATFORM_PBAC_TARGET_DESIGN.md'
    if not path.exists():
        return {'status': 'MISSING', 'common': [], 'byAction': {}}
    lines = path.read_text().splitlines()
    headings = [(i, line) for i, line in enumerate(lines) if re.match(r'^#{1,6} ', line)]
    common, by_action = [], {}
    common_titles = ('### 3.2 ', '### 3.3 ', '### 4.2 ', '### 4.3 ', '### 5.3 ')
    for index, (start, heading) in enumerate(headings):
        end = headings[index + 1][0] if index + 1 < len(headings) else len(lines)
        reference = {'source': path.relative_to(root).as_posix(), 'heading': heading,
                     'startLine': start + 1, 'endLine': end,
                     'status': 'TARGET_CONTRACT_NOT_IMPLEMENTATION_OR_ACCEPTANCE'}
        if heading.startswith(common_titles):
            common.append(reference)
        literals = set(re.findall(r'`([^`\n]+)`', '\n'.join(lines[start:end])))
        for action in actions.intersection(literals):
            by_action.setdefault(action, []).append(reference)
    return {'status': 'REFERENCED_NOT_ACCEPTED', 'binding': binding(path),
            'common': common, 'byAction': by_action}


def runtime_freeze(root, directory, budgets=()):
    """Join the existing runtime truth to review evidence; never infer authorization.

    Literal references are navigation aids, not parsed Java declarations or proof of
    transaction placement. Dynamic registrations remain explicitly unreviewed.
    """
    documents = {name: json.loads((directory / (name + '.json')).read_text())
                 for name in ('catalog', 'schemas', 'runtime')}
    operations = documents['schemas']['operations']
    actions, points = set(), set()
    for operation in operations:
        action = operation['action']
        if action in actions:
            raise ValueError('Duplicate runtime action: ' + action)
        actions.add(action)
        if not operation['executionPoints']:
            raise ValueError('Missing runtime execution point: ' + action)
        for point in operation['executionPoints']:
            if point in points:
                raise ValueError('Ambiguous runtime execution point: ' + point)
            points.add(point)
        attrs = [(a['namespace'], a['name']) for a in operation['attributes']]
        if len(set(attrs)) != len(attrs):
            raise ValueError('Duplicate runtime attribute: ' + action)
    catalog = [(a['action'], a['resource']) for a in documents['catalog']['operations']]
    if len(catalog) != len(actions) or set(catalog) != {(a['action'], a['resource']) for a in operations}:
        raise ValueError('Runtime catalog/schema mismatch')
    owners = {}
    module_file = directory / 'modules.json'
    if module_file.exists():
        modules = json.loads(module_file.read_text())['modules']
        module_ids = set()
        for module in modules:
            if module['id'] in module_ids:
                raise ValueError('Duplicate runtime module')
            module_ids.add(module['id'])
            for action in module['actions']:
                if action in owners:
                    raise ValueError('Ambiguous runtime module owner: ' + action)
                owners[action] = module['id']
        if set(owners) != actions:
            raise ValueError('Runtime module/action mismatch')
    # Index exact string literals once, including nested modules and excluding builds/tests.
    literals = {}
    for path in source_files(root):
        raw = path.read_bytes()
        source = raw.decode('utf-8')
        relative = path.relative_to(root).as_posix()
        module = relative.split('/src/main/java/')[0]
        for match in re.finditer(r'"([^"\n\\]*)"', source):
            literals.setdefault(match.group(1), []).append({
                'source': relative, 'moduleDirectory': module,
                'line': source.count('\n', 0, match.start()) + 1,
                'sourceSha256': hashlib.sha256(raw).hexdigest(),
                'evidence': 'SOURCE_LITERAL_NOT_JAVA_OR_EXECUTION_PROOF'})
    contracts = contract_references(root, actions)
    entries = []
    for operation in sorted(operations, key=lambda row: row['action']):
        action = operation['action']
        entries.append({**operation, 'ownerModule': owners.get(action),
                        'ownerStatus': 'RUNTIME_REGISTERED' if action in owners else 'UNKNOWN',
                        'targetContractReferences': contracts['byAction'].get(action, []),
                        'sourceReferences': {
                            'actionLiteral': literals.get(action, []),
                            'resourceLiteralCandidates': literals.get(operation['resource'], []),
                            'executionPointLiterals': {p: literals.get(p, []) for p in operation['executionPoints']},
                            'moduleLiteral': literals.get(owners.get(action), [])},
                        'review': {field: {'status': 'NOT_REVIEWED', 'evidence': None} for field in (
                            'declarationAndFinalPep', 'subjectAndAuthorizationSources',
                            'trustedAttributeResolverCapabilities', 'currentUsageScope',
                            'consistencyGrade', 'revocationDeadline', 'authorizationLinearizationPoint',
                            'performanceBudgetApplicability')},
                        'status': 'REVIEW_REQUIRED_NOT_PASS'})
    inputs = [binding(directory / (name + '.json')) for name in documents]
    if module_file.exists():
        inputs.append(binding(module_file))
    return {'evidenceLevel': 'RUNTIME_REGISTRY_JOINED_TO_SOURCE_TEXT_NOT_EXECUTION_ACCEPTANCE',
            'status': 'REVIEW_REQUIRED_NOT_PASS', 'inputs': inputs,
            'runtime': documents['runtime'],
            'targetContract': {k: v for k, v in contracts.items() if k != 'byAction'},
            'counts': {'actions': len(actions), 'executionPoints': len(points),
                       'attributes': sum(len(op['attributes']) for op in operations),
                       'runtimeOwnedActions': len(owners)},
            'existingBudgetReferences': [{**binding(path), 'applicability': 'REQUIRES_PER_ACTION_REVIEW'}
                                         for path in budgets], 'operations': entries}


def inventory(root):
    entries = []
    for path in sorted(root.rglob('*.java')):
        relative = path.relative_to(root)
        if not relative.parts[0].startswith('tiny-') or path.is_symlink():
            continue
        if any(part in {'target', 'node_modules', '.git', 'build'} for part in relative.parts):
            continue
        if '/src/main/java/' not in '/' + relative.as_posix():
            continue
        source = path.read_bytes()
        text = source.decode('utf-8')
        digest = hashlib.sha256(source).hexdigest()
        for match in PATTERN.finditer(text):
            line = text.count('\n', 0, match.start()) + 1
            entries.append({'source': str(path.relative_to(root)), 'line': line,
                            'annotation': match.group(1), 'sourceSha256': digest,
                            'reviewStatus': 'UNREVIEWED'})
    counts = {}
    for entry in entries:
        key = entry['annotation']
        counts[key] = counts.get(key, 0) + 1
    return {'schemaVersion': 1, 'evidenceLevel': 'SOURCE_TEXT_ONLY',
            'counts': counts, 'entries': entries}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--runtime-directory', type=Path,
                        help='Existing actual-app catalog.json/schemas.json/runtime.json; optional modules.json')
    parser.add_argument('--budget-reference', type=Path, action='append', default=[])
    args = parser.parse_args()
    result = inventory(ROOT)
    if args.runtime_directory:
        result['runtimeFreeze'] = runtime_freeze(ROOT, args.runtime_directory, args.budget_reference)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with os.fdopen(os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_TRUNC | os.O_NOFOLLOW, 0o600), 'w') as output:
        os.fchmod(output.fileno(), 0o600)
        output.write(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'counts': result['counts'], 'total': len(result['entries'])}))
