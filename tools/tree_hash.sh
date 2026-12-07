# Wakelu 1.0 lane FXR (CODE S7): the ONE definition of "the tree" a compiled classes.jar belongs to, shared by
# tools/check.sh (writes build-manual/check-<tag>/classes.tree next to classes.jar) and tools/suites10.sh (refuses to
# run app2 / c2 against a classes.jar built from another tree). Sourced library (no `set` here). Local only: aapt2 from
# tools/env.sh (seconds), never kotlinc.
#   source tools/env.sh; source tools/tree_hash.sh
#   tree_rjava <root> <scratch-dir>   aapt2 compile + link exactly as check.sh does -> <scratch>/gen/$PKG_PATH/R.java
#                                     (logs in <scratch>/aapt2.log; rc 1 = compile failed, 2 = link failed)
#   tree_hash <root> <R.java>         sha256 of (every app/src/main/java/**/*.kt sha256 line, C-sorted) + sha256 of R.java
tree_rjava() {
  local root="$1" s="$2" proj="$1/app/src/main"
  mkdir -p "$s/compiled" "$s/gen" "$proj/assets"     # assets: git can't carry the empty dir (CODE S2)
  "$BT/aapt2" compile --dir "$proj/res" -o "$s/compiled/res.zip" 2> "$s/aapt2.log" || return 1
  "$BT/aapt2" link -o "$s/base.apk" -I "$ANDROID_JAR" --manifest "$proj/AndroidManifest.xml" -A "$proj/assets" \
    --java "$s/gen" --min-sdk-version $MIN_SDK --target-sdk-version 36 "$s/compiled/res.zip" 2>> "$s/aapt2.log" || return 2
}
tree_hash() {
  local root="$1" rj="$2" f
  local -a srcs
  mapfile -t srcs < <(cd "$root" && find app/src/main/java -name '*.kt' | LC_ALL=C sort)
  ( cd "$root" && for f in "${srcs[@]}"; do sha256sum "$f"; done; sha256sum < "$rj" ) | sha256sum | cut -c1-64
}
