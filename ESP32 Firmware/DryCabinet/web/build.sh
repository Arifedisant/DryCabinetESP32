#!/bin/sh
# Packs index.html and the icon into ../Page.h. Run it after every change of the page.
cd "$(dirname "$0")" || exit 1
bytes() { xxd -i | tr -d ' \n'; }
{
  echo "// Made by web/build.sh from web/index.html and web/icon.png. Do not edit."
  echo "#pragma once"
  echo "#include <Arduino.h>"
  printf 'const uint8_t PAGE_GZ[] PROGMEM = {'; gzip -9 -n -c index.html | bytes; echo "};"
  printf 'const uint8_t ICON_PNG[] PROGMEM = {'; bytes < icon.png; echo "};"
} > ../Page.h
