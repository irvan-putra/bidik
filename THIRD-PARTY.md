# Third-party components

## DejaVu Sans Bold (tools/fonts/DejaVuSans-Bold.ttf)

The badge font used by tools/badge_icon.py, vendored so every machine -
including CI runners - rasterizes the version strip from the identical
font file. The generator refuses any file whose SHA-256 differs.

- Source: DejaVu fonts project, https://dejavu-fonts.github.io/
- SHA-256: d1c3ff99f1e1ce1827a33efd4dad81f40babda06bff9e43bd7591c86662a287b
- License: Bitstream Vera license (permissive); full text in
  tools/fonts/LICENSE-DejaVu.txt

## rnnoise (app/src/main/cpp/rnnoise)

The noise remover behind the Clean up button, vendored unchanged so the
native build needs no network and what runs on the phone is what is in
the repo. It runs on the phone, on saved files only.

- Source: Xiph.Org and Mozilla, https://gitlab.xiph.org/xiph/rnnoise
- Copyright: 2003-2004 Mark Borgerding, 2005-2017 Xiph.Org Foundation,
  2007-2017 Jean-Marc Valin, 2017 Mozilla
- License: BSD-3-Clause; full text in app/src/main/cpp/rnnoise/COPYING
