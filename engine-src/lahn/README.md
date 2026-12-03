# Clear-mistake (لحن جلي) check

Tools that produce and validate the on-device pronunciation check (`LahnCore.kt` / `LahnChecker.kt`).

- Model: [HisnLabs/tajweed-v2](https://huggingface.co/HisnLabs/tajweed-v2), `onnx/model-int8.onnx` (Apache-2.0),
  bundled as `android-app/app/src/main/assets/lahn/model-int8.onnx`.
- Reference: `gen.py` phonetizes every ayah with [quran-transcript](https://github.com/obadx/quran-transcript) (MIT,
  Tanzil text) through the model's rule engine `imam.py`, per word in four forms (connected, stop, start, alone), into
  `assets/lahn/ref-hafs.bin` (gzip). Ayat whose word count differs from the app's mushaf are left empty (4 ayat).
- `port.py` + `jali.py`: the Python mirror of `LahnCore.kt`. `fixtures.py` writes the unit-test fixtures
  (`app/src/test/resources/lahn-fixtures.json`); `LahnCoreTest` checks the Kotlin port gives the same result.
- `synth2.py`: evaluation on professional recitations (everyayah.com), with synthetic mistakes (one vowel or letter of
  the reference changed). At the app's threshold (0.9): about 80 % of single vowel / letter changes found; about 1 in
  20 correctly recited ayat gets a false mark (studio audio; phone audio is noisier).

Setup: `pip install onnxruntime numpy Levenshtein quran-transcript soundfile soxr`, download `imam.py`, `config.json`
and `onnx/model-int8.onnx` from the model repo next to these scripts (`../tw2` in the scripts' paths), and
faster-whisper's `feature_extractor.py` (`../fwdl`).
