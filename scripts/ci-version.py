#!/usr/bin/env python3
"""Validate VERSION_NAME_RAW and compute the matching versionCode.

Scheme agreed with the app owner (see android/app/build.gradle and
.github/workflows/android-build.yml):

    versionCode = major * 10000 + minor * 100 + patch
    1.0.0 -> 10000, 1.1.0 -> 10100, 1.1.1 -> 10101

major.minor or major.minor.patch, non-negative integers, no leading zeros.
minor/patch in [0, 99]. versionCode in [1, 2_100_000_000].
"""
import os
import re
import sys

VERSION_RE = re.compile(r'(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:\.(0|[1-9][0-9]*))?')


def main():
    raw = os.environ.get('VERSION_NAME_RAW', '')
    match = VERSION_RE.fullmatch(raw)
    if not match:
        raise SystemExit(
            'Ожидается major.minor или major.minor.patch без ведущих нулей, получено: %r' % raw
        )
    major = int(match.group(1))
    minor = int(match.group(2))
    patch = int(match.group(3) or '0')
    if minor > 99 or patch > 99:
        raise SystemExit('minor и patch должны быть от 0 до 99')
    code = major * 10000 + minor * 100 + patch
    if not 1 <= code <= 2_100_000_000:
        raise SystemExit('versionCode вне диапазона Google Play')

    github_env = os.environ.get('GITHUB_ENV')
    if github_env:
        with open(github_env, 'a', encoding='utf-8') as f:
            f.write('VERSION_NAME=%s\n' % raw)
            f.write('VERSION_CODE=%d\n' % code)
    print('versionName=%s; versionCode=%d. Сверьте с Play Console перед загрузкой!' % (raw, code))


if __name__ == '__main__':
    main()
