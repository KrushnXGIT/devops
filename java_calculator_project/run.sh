#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p out
javac -d out src/*.java test/*.java
java -cp out mycalculatortest
java -cp out mycalculator
