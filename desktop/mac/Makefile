contents := target/Fingertip.app/Contents
resources := $(contents)/Resources
icons := target/Fingertip.iconset
export MACOSX_DEPLOYMENT_TARGET := 14.4

.PHONY: app
app:
	cargo build --release --locked
	mkdir -p $(contents)/MacOS $(resources)/mac $(resources)/plugin $(icons)
	cp Info.plist $(contents)/
	cp target/release/fingertip $(contents)/MacOS/Fingertip
	cp bridge.mjs $(resources)/mac/
	cp ../plugin/pairing.mjs ../plugin/rpc.mjs ../plugin/transport.mjs ../plugin/spake.mjs $(resources)/plugin/
	set -e; for package in curves hashes; do \
		src=../node_modules/@noble/$$package; \
		dest=$(resources)/node_modules/@noble/$$package; \
		mkdir -p $$dest; \
		cp $$src/*.js $$src/LICENSE $$src/package.json $$dest/; \
	done
	mkdir -p $(resources)/node_modules/@noble/curves/abstract
	cp ../node_modules/@noble/curves/abstract/*.js $(resources)/node_modules/@noble/curves/abstract/
	set -e; for size in 16 32 128 256 512; do \
		base=$(icons)/icon_$${size}x$$size; \
		rsvg-convert -w $$size ../plugin/assets/icon.svg -o $$base.png; \
		rsvg-convert -w $$((size * 2)) ../plugin/assets/icon.svg -o $$base@2x.png; \
	done
	iconutil -c icns $(icons) -o $(resources)/Fingertip.icns
	codesign --force --sign - target/Fingertip.app
	codesign --verify --strict target/Fingertip.app
