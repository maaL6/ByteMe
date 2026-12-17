#!/usr/bin/env bash
set -euo pipefail

if (( $# < 1 )); then
    echo 'Usage: bash scripts/package-phase2.sh OUTPUT_DIR [MIGRATION.sql ...]' >&2
    exit 2
fi

output=$1
shift
if ! git diff --quiet HEAD -- || [[ -n $(git ls-files --others --exclude-standard -- src .mvn pom.xml mvnw) ]]; then
    echo 'Build from a clean commit so the recorded SHA matches the source.' >&2
    exit 1
fi
if [[ -e $output ]]; then
    echo "Output already exists: $output" >&2
    exit 1
fi

for migration in "$@"; do
    if ! git ls-files --error-unmatch -- "$migration" > /dev/null; then
        echo "Migration must belong to the recorded commit: $migration" >&2
        exit 1
    fi
done

bash ./mvnw -B -DskipTests clean package
mkdir -p "$output"
cp target/application.jar src/main/resources/db/schema.sql "$output/"
git rev-parse HEAD > "$output/commit.txt"
index=0
for migration in "$@"; do
    index=$((index + 1))
    cp "$migration" "$output/migration-$(printf '%04d' "$index").sql"
done
