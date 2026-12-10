# Release builds leave out unused code (isMinifyEnabled) but keep every name, so stack traces in crash reports
# read as the source does without a mapping file.
-dontobfuscate
