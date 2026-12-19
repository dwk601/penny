"""Noninteractive Room 12 replacement rehearsal. Requires a clean, rootable API 35
emulator with Pixel Launcher. Builds and installs a signed probe from UpgradeProbe.java.
Leaves the candidate and probe installed; never clears package data."""
import argparse
import hashlib
import io
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import sys
import tarfile
import tempfile
import time
import xml.etree.ElementTree as ET
from zipfile import ZipFile

PKG = 'com.dwk.flowmoney'
HOME = 'com.google.android.apps.nexuslauncher'
SDK = Path.home() / 'Library/Android/sdk'
TOOLS = SDK / 'build-tools/37.0.0'
CERT = 'a97b3931b3283d8d4b025da20aeb60600a8b7f146ccfaf959d0ffb8ac8db7341'
ADB: tuple


def require(ok, why):
    if not ok:
        raise RuntimeError(why)


def run(*args):
    return subprocess.check_output(args, timeout=90, text=True).strip()


def adb(*args):
    return run(*ADB, *args)


def shell(command):
    return adb('shell', command)


def preflight(serial, avd_name):
    global ADB
    require(re.fullmatch(r'emulator-[0-9]+', serial), 'expected emulator-PORT serial')
    ADB = (SDK / 'platform-tools/adb', '-s', serial)
    require(adb('get-serialno') == serial, 'wrong emulator')
    qemu = shell('getprop ro.kernel.qemu') == '1' or shell('getprop ro.boot.qemu') == '1'
    require(qemu and shell('am get-current-user') == '0', 'not emulator user 0')
    if avd_name is not None:
        require(avd_name and adb('emu', 'avd', 'name').splitlines()[0] == avd_name, 'wrong AVD')
    adb('root')
    adb('wait-for-device')
    require(shell('id -u') == '0' and shell('am get-current-user') == '0', 'root/user check')
    packages = shell('pm list packages -u --user 0').splitlines()
    require('package:android' in packages and 'package:' + PKG not in packages and
            'package:penny.probe' not in packages, 'need clean AVD; app or probe already present')


def digest(data):
    return hashlib.sha256(data).hexdigest()


def apk(path, version, code, debug):
    before = digest(path.read_bytes())
    info = run(TOOLS / 'aapt', 'dump', 'badging', path)
    require(info.startswith(f"package: name='{PKG}' versionCode='{code}' versionName='{version}' ") and
            ('application-debuggable' in info.splitlines()) == debug, 'APK metadata')
    signatures = run(TOOLS / 'apksigner', 'verify', '--verbose', '--print-certs', path)
    require('Number of signers: 1' in signatures.splitlines() and
            re.findall(r'certificate SHA-256 digest: (\w+)', signatures) == [CERT], 'single pinned signer required')
    require(digest(path.read_bytes()) == before, 'APK changed during verification')
    return before


def installed(expected):
    path = shell('pm path --user 0 ' + PKG)
    require(re.fullmatch(r'package:/data/app/[\w.=/+~-]+/base\.apk', path), 'unexpected installed APK path')
    require(shell('sha256sum ' + path[8:]).split()[0] == expected, 'installed bytes differ from verified APK')
    rows = shell('pm list packages -U --user 0 ' + PKG).splitlines()
    uid, = [s.split(':')[-1] for s in rows if s.startswith('package:' + PKG + ' uid:')]
    require(uid.isdigit() and int(uid) >= 10000, 'invalid UID')
    return uid


def build_probe(tmp):
    jar = SDK / 'platforms/android-36/android.jar'
    manifest = tmp / 'AndroidManifest.xml'
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="penny.probe">
        <uses-sdk android:minSdkVersion="35" android:targetSdkVersion="35"/>
        <application android:allowBackup="false"/>
        <instrumentation android:name=".UpgradeProbe" android:targetPackage="{PKG}"/>
    </manifest>''')
    unsigned = tmp / 'probe.apk'
    run(TOOLS / 'aapt2', 'link', '-I', jar, '--manifest', manifest, '-o', unsigned)
    run('javac', '--release', '11', '-cp', jar, '-d', tmp, Path(__file__).with_name('UpgradeProbe.java'))
    run(TOOLS / 'd8', '--min-api', '35', '--lib', jar, '--output', tmp, tmp / 'penny/probe/UpgradeProbe.class')
    with ZipFile(unsigned, 'a') as archive:
        archive.write(tmp / 'classes.dex', 'classes.dex')
    signed = tmp / 'signed.apk'
    run(TOOLS / 'apksigner', 'sign', '--ks', Path.home() / '.android/debug.keystore', '--ks-key-alias',
        'androiddebugkey', '--ks-pass', 'pass:android', '--out', signed, unsigned)
    return signed


def probe(mode, uid):
    output = shell(f'am instrument -w -e mode {mode} penny.probe/.UpgradeProbe')
    require(output.splitlines() == [f'INSTRUMENTATION_RESULT: proof={mode}:{uid}', 'INSTRUMENTATION_CODE: -1'],
            'credential probe ' + mode + ' failed: ' + output[:200])


def ui(find, description):
    for _ in range(5):
        xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        if '</hierarchy>' in xml:
            root = ET.fromstring(xml[:xml.index('</hierarchy>') + 12])
            found = find(root)
            if found is not None:
                return found
        time.sleep(.5)
    raise RuntimeError('UI missing: ' + description)


def tap(label, package=HOME, resource=False, *, long_press=False):
    def locate(root):
        matches = [n for n in root.iter('node') if n.get('package') == package and
                   (n.get('resource-id') == package + ':id/' + label if resource else
                    n.get('text') == label and n.get('class') != 'android.widget.EditText')]
        return matches[0] if len(matches) == 1 else None
    node = ui(locate, label)
    left, top, right, bottom = map(int, re.findall(r'-?\d+', node.get('bounds')))
    require(0 <= left < right and 0 <= top < bottom, 'invalid bounds: ' + label)
    center = f'{(left+right)//2} {(top+bottom)//2}'
    shell(f'input swipe {center} {center} 900' if long_press else f'input tap {center}')


def selected(tab):
    def check(root):
        labels = [child.get('text') for node in root.iter('node') if node.get('package') == PKG and
                  node.get('selected') == 'true' for child in node.iter('node')
                  if child.get('text') in ('Overview', 'Transactions', 'Insights')]
        return True if labels == [tab] else None
    ui(check, tab)


def launch():
    require('Status: ok' in shell('am start -W ' + PKG + '/.MainActivity'), 'launch failed')
    selected('Overview')


def home():
    shell('input keyevent HOME')


def bind(uid):
    home()
    tap('workspace', resource=True, long_press=True)
    tap('Widgets')
    tap('widgets_search_bar_edit_text', resource=True)
    shell('input text Penny')
    tap('Penny')
    tap('Sample')
    tap('Add')
    deadline = time.monotonic() + 10
    while binding(uid, allow_pending=True) is None:
        require(time.monotonic() < deadline, 'timed out waiting for Penny widget')
        time.sleep(.25)
    shell('input keyevent BACK')
    home()


def binding(uid, *, allow_pending=False):
    dump = shell('dumpsys appwidget')
    provider = 'provider=ProviderId{user:0, app:' + uid + ', cmp:ComponentInfo{' + PKG + '/' + PKG + '.PennyWidgetProvider}}'
    if allow_pending and provider not in dump:
        return None
    require(dump.count(provider) == 1, 'expected exactly one Penny widget')
    match = re.search(r'\[\d+\] id=(\d+)\s+host=(HostId\{user:0, app:\d+, hostId:\d+, pkg:' +
                      re.escape(HOME) + r'\})\s+' + re.escape(provider), dump)
    require(match, 'not a launcher binding')
    return match.groups()


def fresh_editor(root):
    # Compose may expose a button's label on a child, or as a content description.
    # Save can be disabled until the first digit is entered.
    digits = set()
    save = False
    for node in root.iter('node'):
        if node.get('package') != PKG:
            continue
        labels = {node.get(key, '').strip().casefold() for key in ('text', 'content-desc')}
        if labels & {'edit transaction', 'save changes'}:
            return None
        if labels & {'save', 'save expense', 'save transaction'}:
            save = True
        if node.get('clickable') == 'true' and node.get('enabled') == 'true':
            for child in node.iter('node'):
                for key in ('text', 'content-desc'):
                    match = re.fullmatch(r'(?:digit )?([0-9])', child.get(key, '').strip(), re.I)
                    if match:
                        digits.add(match[1])
    return True if save and len(digits) == 10 else None


def routes():
    launch()
    tap('Insights', PKG)
    selected('Insights')
    home()
    tap('widget_amount', PKG, True)
    selected('Overview')
    home()
    tap('widget_add_button', PKG, True)
    ui(fresh_editor, 'fresh transaction editor with ten keypad digits and Save')


def database(tmp, name, files):
    # Replay the stopped app's WAL on a private copy, never checkpoint the live DB.
    path = tmp / Path(name).name
    for suffix in ('', '-wal'):
        if name + suffix in files:
            Path(str(path) + suffix).write_bytes(files.pop(name + suffix))
    files.pop(name + '-shm', None)  # transient WAL index
    db = sqlite3.connect(path)
    try:
        checkpoint = db.execute('pragma wal_checkpoint(truncate)').fetchone()
        require(checkpoint in ((0, 0, 0), (0, -1, -1)), 'checkpoint failed')
        require(db.execute('pragma quick_check').fetchall() == [('ok',)], 'quick_check failed')
        version = db.execute('pragma user_version').fetchone()[0]
        if name.endswith('flow_money.db'):
            require(version == 12 and db.execute('select identity_hash from room_master_table where id=42').fetchone()
                    == ('35b24fdebd9dc684d1c9418e2c1822cc',), 'unexpected Room schema')
            require(db.execute('select count(*) from transactions').fetchone() == (5,) and
                    db.execute('select isPaused from simplefin_profile').fetchall() == [(1,)], 'fixture incomplete')
        schema = db.execute('select type,name,tbl_name,sql from sqlite_master order by type,name').fetchall()
        rows = {table: sorted(db.execute('select * from "' + table.replace('"', '""') + '"'), key=repr)
                for kind, table, _, _ in schema if kind == 'table'}
        if name.endswith('androidx.work.workdb'):
            # WorkManager records the rehearsal's own force-stop on next startup.
            rows['Preference'] = [row for row in rows['Preference'] if row[0] != 'last_force_stop_ms']
        return checkpoint, version, schema, rows
    finally:
        db.close()


def snapshot(tmp, expected):
    shell('am force-stop ' + PKG)
    uid = installed(expected)
    require(not shell('pidof ' + PKG + ' || true'), 'app still running')
    raw = subprocess.check_output([*ADB, 'exec-out', f'cd /data/user/0/{PKG} && tar cf - databases shared_prefs files no_backup'], timeout=60)
    files = {}
    with tarfile.open(fileobj=io.BytesIO(raw)) as archive:
        for member in archive:
            require(member.isfile() or member.isdir(), 'unexpected private file type')
            files[member.name] = archive.extractfile(member).read() if member.isfile() else None
    for pref, key in [('flow_money', 'room_migrated'), ('simplefin_migration_cleanup', 'v5_disconnection_complete'),
                      ('transaction_location_backfill', 'v11_location_backfill_complete')]:
        root = ET.fromstring(files[f'shared_prefs/{pref}.xml'])
        require(root.find(f"boolean[@name='{key}'][@value='true']") is not None, 'migration incomplete')
    for name in ('shared_prefs/simplefin_schedule.xml', 'shared_prefs/gemini_status.xml', 'files/penny-marker',
                 'no_backup/penny-marker', 'no_backup/simplefin_access_url.bin'):
        require(files[name], 'missing ' + name)
    # AndroidX ProfileVerifier caches per-APK update time and compilation status, not user data.
    profile = files.pop('files/profileInstalled')
    require(len(profile) == 24 and profile[:4] == b'\0\0\0\1', 'unexpected profile cache')
    stamp = files.pop('files/profileinstaller_profileWrittenFor_lastUpdateTime.dat', None)
    require(stamp is None or stamp == profile[8:16], 'unexpected AndroidX profile install timestamp')
    result = {'uid': uid, 'widget': binding(uid)}
    for name in ('databases/flow_money.db', 'no_backup/androidx.work.workdb'):
        require(files[name], 'missing ' + name)
        result[name] = database(tmp, name, files)
    result.update({k: digest(v) if v is not None else 'directory' for k, v in files.items()})
    return result


def main():
    parser = argparse.ArgumentParser(prog='scripts/verify-upgrade.sh --same-schema', description=__doc__,
                                     allow_abbrev=False)
    parser.add_argument('--serial', required=True, help='disposable emulator serial (emulator-PORT)')
    parser.add_argument('--avd-name', help='also require this exact AVD name before rooting')
    parser.add_argument('--old-apk', required=True, type=Path, help='archived 1.1.7/123 debug APK at 2b6306a')
    parser.add_argument('--new-apk', required=True, type=Path, help='same-signed non-debuggable replacement APK')
    parser.add_argument('--new-version-name', required=True, help='1.1.8 (1.1.7 for tooling proof only)')
    parser.add_argument('--new-version-code', required=True, help='124 (123 for tooling proof only)')
    args = parser.parse_args()
    name, code = args.new_version_name, args.new_version_code
    require((name, code) in [('1.1.7', '123'), ('1.1.8', '124')], 'unsupported transition')
    preflight(args.serial, args.avd_name)
    old = apk(args.old_apk, '1.1.7', '123', True)
    require(old == '110733bec621f2b289b2278ddf3468dd6484467bff60b535a5428377c73391c6', 'wrong archive')
    new = apk(args.new_apk, name, code, False)
    os.umask(0o077)
    with tempfile.TemporaryDirectory(prefix='penny-upgrade-', dir=os.environ.get('TMPDIR') or '/tmp') as directory:
        tmp = Path(directory)
        require(tmp.stat().st_mode & 0o777 == 0o700, 'scratch must be private')
        helper = build_probe(tmp)
        require('Success' in adb('install', args.old_apk), 'archive install')
        uid = installed(old)
        print('archive_sha256=' + old, 'uid=' + uid, flush=True)
        require('Success' in adb('install', helper), 'probe install')
        launch()
        probe('seed', uid)
        launch()
        bind(uid)
        before = snapshot(tmp, old)
        require('Success' in adb('install', '-r', args.new_apk), 'replacement')
        require(installed(new) == uid and binding(uid) == before['widget'], 'replacement identity')
        routes()
        probe('verify', uid)
        after = snapshot(tmp, new)
        changed = sorted(k for k in before.keys() | after.keys() if before.get(k) != after.get(k))
        require(not changed, 'fingerprint mismatch: ' + ', '.join(changed))
    print(f'''PASS
scope={'tooling-only' if code == '123' else 'release'}
transition=1.1.7/123->{name}/{code}
candidate_sha256={new}
db_user_version=12->12
schema_delta=none
sqlite_quick_check=ok
canonical_fingerprint=matched
uid=preserved
widget_binding=preserved
widget_routes=overview,add_transaction
simplefin_credential=decrypt-verified''')


if __name__ == '__main__':
    try:
        main()
    except Exception as error:
        sys.exit('BLOCKED: ' + str(error))
