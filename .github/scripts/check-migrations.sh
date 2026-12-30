#!/usr/bin/env bash
# 마이그레이션 파일 검사 (CI 와 로컬에서 같이 써요)
#   1. 이름이 V<번호>__<설명>.sql 모양인지
#   2. 같은 번호가 두 개 있는지 → 있으면 서버가 켜지지 않아요 (V39·V46·V48·V59 때 실제로 있었어요)
# 실행: bash .github/scripts/check-migrations.sh
set -euo pipefail

dir="${1:-backend/src/main/resources/db/migration}"
fail=0

if [ ! -d "$dir" ]; then
  echo "마이그레이션 폴더가 없어요: $dir"
  exit 1
fi

# 1. 이름 규칙
while IFS= read -r f; do
  name="$(basename "$f")"
  if ! [[ "$name" =~ ^V[0-9]+__[^[:space:]]+\.sql$ ]]; then
    echo "::error file=$f::이름이 V<번호>__<설명>.sql 모양이 아니에요: $name"
    fail=1
  fi
done < <(find "$dir" -maxdepth 1 -type f -name '*.sql' | sort)

# 2. 번호 겹침
dups="$(find "$dir" -maxdepth 1 -type f -name 'V*__*.sql' -printf '%f\n' \
  | sed -E 's/^V([0-9]+)__.*/\1/' | sort -n | uniq -d)"
for v in $dups; do
  files="$(find "$dir" -maxdepth 1 -type f -name "V${v}__*.sql" -printf '%f ' )"
  echo "::error::V${v} 번호가 겹쳐요: ${files}— 나중에 들어온 쪽 번호를 develop 의 마지막 번호 다음으로 바꿔 주세요"
  fail=1
done

count="$(find "$dir" -maxdepth 1 -type f -name 'V*__*.sql' | wc -l)"
last="$(find "$dir" -maxdepth 1 -type f -name 'V*__*.sql' -printf '%f\n' | sed -E 's/^V([0-9]+)__.*/\1/' | sort -n | tail -1)"

if [ "$fail" -ne 0 ]; then
  exit 1
fi
echo "마이그레이션 ${count}개, 마지막 번호 V${last}. 겹치는 번호 없어요. 새 파일은 V$((last + 1)) 부터 써요."
