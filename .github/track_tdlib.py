"""Pin both official cores without running upstream code in the write job."""
import json
import os
import re
import subprocess
from pathlib import Path

TD = 'TMessagesProj/jni/td'
URL = 'https://github.com/tdlib/td.git'
SCHEME = 'td/generate/scheme/td_api.tl'


def git(*args):
    return subprocess.check_output(['git', *args], text=True).strip()


def bump(text):
    code, = re.findall(r'(?m)^ *versionCode (\d+) *$', text)
    name, = re.findall(r"(?m)^ *versionName '(\d+\.\d+\.\d+)' *$", text)
    prefix, patch = name.rsplit('.', 1)
    return text.replace(f'versionCode {code}', f'versionCode {int(code)+1}', 1).replace(
        f"versionName '{name}'", f"versionName '{prefix}.{int(patch)+1}'", 1)


def schema(text):
    return {name: (result, set(fields.split())) for name, fields, result in
            re.findall(r'^(\w+) (.*?)= (\w+);', text, re.M)}


def check_api(old, new, sources):
    used = set(re.findall(r'\btd\("(\w+)"\s*[,)]', sources))
    used.update(name for name in old if f'"{name}"' in sources)
    broken = []
    for name in sorted(used):
        if name not in new:
            broken.append(name)
        elif name in old:
            result, fields = old[name]
            if result != new[name][0] or not fields.issubset(new[name][1]):
                broken.append(name)
    if broken:
        raise SystemExit('Review incompatible TDLib declarations: ' + ', '.join(broken))


def mihomo_pin(release):
    tag = release['tag_name']
    if not re.fullmatch(r'v[0-9]+[.][0-9]+[.][0-9]+', tag) or release['prerelease'] or release['draft']:
        raise SystemExit('Invalid Mihomo release')
    lines = ['version=' + tag]
    for arch in ('386', 'armv7', 'amd64', 'arm64-v8'):
        name = f'mihomo-android-{arch}-{tag}.gz'
        asset, = [a for a in release['assets'] if a['name'] == name]
        digest = asset.get('digest') or ''
        if not re.fullmatch(r'sha256:[0-9a-f]{64}', digest):
            raise SystemExit('Missing digest for ' + name)
        lines.append(arch + '=' + digest[7:])
    return '\n'.join(lines) + '\n'


def main():
    pin = Path('app/mihomo.properties')
    release = json.loads(subprocess.check_output(['gh', 'api', 'repos/MetaCubeX/mihomo/releases/latest']))
    updated = mihomo_pin(release)
    current = pin.read_text()
    if updated != current and updated.splitlines()[0] == current.splitlines()[0]:
        raise SystemExit('Review changed Mihomo digests for the same version')
    old = git('rev-parse', 'HEAD:' + TD)
    new = git('ls-remote', '--exit-code', URL, 'refs/heads/master').split()[0]
    if not re.fullmatch('[a-f0-9]{40}', new):
        raise SystemExit('Invalid upstream revision')
    if old == new and updated == current:
        print('Both cores current:', old, release['tag_name'])
        return
    if old != new:
        for sha in (old, new):
            git('fetch', '--no-tags', '--depth=1', URL, sha)
        sources = '\n'.join(p.read_text() for p in Path('app/src/main/java').rglob('*.kt'))
        check_api(schema(git('show', old + ':' + SCHEME)), schema(git('show', new + ':' + SCHEME)), sources)
        git('update-index', '--cacheinfo', f'160000,{new},{TD}')
    pin.write_text(updated)
    gradle = Path('app/build.gradle')
    gradle.write_text(bump(gradle.read_text()))
    git('add', str(gradle), str(pin))
    git('-c', 'user.name=github-actions[bot]', '-c', 'user.email=41898282+github-actions[bot]@users.noreply.github.com',
        'commit', '-m', 'Track official cores ' + new + ' ' + release['tag_name'])
    git('push', 'origin', 'HEAD:refs/heads/main')
    with open(os.environ['GITHUB_OUTPUT'], 'a') as out:
        print('changed=true', file=out)


if __name__ == '__main__':
    main()
