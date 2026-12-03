#!/usr/bin/env bash
# Read-only retirement guard. Governed data owns authorization configuration;
# existing business providers own only executable points and trusted fact types.
set -euo pipefail
cd "$(dirname "$0")/../.."

inventory='scripts/platform/retired-authorization-metadata.txt'
[[ -f "$inventory" ]] || { echo 'FAIL: reviewed retirement inventory is missing' >&2; exit 1; }
retired=()
while IFS= read -r type; do
  [[ -z "$type" || "$type" == \#* ]] || retired+=("$type")
done < "$inventory"
[[ ${#retired[@]} -eq 81 ]] || { echo 'FAIL: exact 81-type retirement inventory required' >&2; exit 1; }
[[ $(printf '%s\n' "${retired[@]}" | sort -u | wc -l | tr -d ' ') -eq 81 ]] || {
  echo 'FAIL: duplicate retired type in reviewed inventory' >&2; exit 1;
}

# Include tests and executable maintenance tools: a stale fixture/import must not
# silently preserve a removed runtime declaration. Historic evidence prose is excluded.
sources=()
while IFS= read -r source; do sources+=("$source"); done < <(rg --files tiny-* scripts -g '*.java' | sort)
[[ ${#sources[@]} -gt 0 ]] || { echo 'FAIL: source inventory is empty' >&2; exit 1; }
pattern=''
for type in "${retired[@]}"; do
  simple="${type##*.}"
  pattern="${pattern:+$pattern|}\b${simple}\b"
done
if rg -n "$pattern" "${sources[@]}"; then
  echo 'FAIL: retired Metadata source or Java reference remains' >&2; exit 1;
fi
if rg --files tiny-* -g '*Metadata.java' | rg .; then
  echo 'FAIL: standalone Metadata declaration remains; integrate actual facts/protocols at their owner' >&2; exit 1;
fi

# Incremental compiler outputs are part of runtime evidence. Maven generate-sources
# removes only these reviewed retired classes, never whole target directories.
compiled_pattern=''
for type in "${retired[@]}"; do
  relative="${type//.//}"
  compiled_pattern="${compiled_pattern:+$compiled_pattern|}${relative}"
done
stale=$(rg --files --no-ignore tiny-* -g '*.class' | rg "/target/classes/($compiled_pattern)(\\\$[^/]*)?\\.class\$" || true)
if [[ -n "$stale" ]]; then
  echo "$stale"
  echo 'FAIL: retired compiled classes remain; run module generate-sources before IDEA verification' >&2; exit 1;
fi

providers=()
while IFS= read -r file; do providers+=("$file"); done < <(
  rg --files tiny-* -g '*OperationContracts.java' | rg '/src/main/java/com/tiny/platform/authorization/contracts/' | sort
)
[[ ${#providers[@]} -eq 10 ]] || { echo 'FAIL: complete set of 10 business execution providers required' >&2; exit 1; }
if rg -n '"[a-z][a-z0-9-]*(:[a-z0-9-]+){2,}"|new OperationRegistry\.Operation|implements OperationContractProvider|Metadata|Effect\.ALLOW|new PolicyModel\.(Policy|Grant)|new AccountBaselineSnapshot' "${providers[@]}"; then
  echo 'FAIL: business provider contains customer permission, Metadata forwarding or default ALLOW configuration' >&2; exit 1;
fi
runtime=()
while IFS= read -r source; do runtime+=("$source"); done < <(printf '%s\n' "${sources[@]}" | rg '/src/main/java/')
if rg -n '\b(CodeOwnedMetadataCatalog|OperationContractProvider|AccountSelfServiceBaseline|AccountNavigationBaseline)\b|__CONFIGURED_OPERATIONS__' "${runtime[@]}"; then
  echo 'FAIL: retired static configuration or incomplete registry wiring remains' >&2; exit 1;
fi

descriptors=()
while IFS= read -r file; do descriptors+=("$file"); done < <(
  rg --files tiny-* -g 'com.tiny.platform.accesscontrol.domain.pbac.ExecutionContractProvider' | rg '/src/main/resources/META-INF/services/'
)
[[ ${#descriptors[@]} -eq 10 ]] || { echo 'FAIL: execution provider SPI registration incomplete' >&2; exit 1; }
for provider in "${providers[@]}"; do
  package=$(sed -n 's/^package \([^;]*\);/\1/p' "$provider")
  class="${provider##*/}"; class="${class%.java}"
  descriptor="${provider%%/src/main/java/*}/src/main/resources/META-INF/services/com.tiny.platform.accesscontrol.domain.pbac.ExecutionContractProvider"
  if [[ -z "$package" || ! -f "$descriptor" ]] || ! rg -q 'implements ExecutionContractProvider\b' "$provider" \
      || ! rg -Fxq "$package.$class" "$descriptor"; then
    echo "FAIL: execution provider is not explicitly registered: $provider" >&2; exit 1;
  fi
done
echo 'PASS: 81 reviewed Metadata types and references retired; 10 direct providers contain no permission/default ALLOW configuration'
echo 'Scope: source/compiled retirement guard; governed publication, object PEP and real HTTP/UI still require dedicated tests'
