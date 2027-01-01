# Puts XcodeGen, which makes the Xcode project from project.yml, on the machine. Homebrew took 8 minutes to build it.
set -e
cd "$(mktemp -d)"; curl -sSfLO https://github.com/yonaskolb/XcodeGen/releases/download/2.49.1/xcodegen.zip
echo "85a9fc411a8d0c1679093b9cd56f6cc4d6b360758eb8a0819cc730e10730f63b  xcodegen.zip" | shasum -a 256 -c -
unzip -q xcodegen.zip; echo "$PWD/xcodegen/bin" >> "$GITHUB_PATH"
