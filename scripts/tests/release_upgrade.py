"""Noninteractive signed replacement rehearsal. Requires a clean, rootable API 35
emulator with Pixel Launcher. Builds and installs a signed probe from UpgradeProbe.java.
Leaves the candidate and probe installed; never clears package data."""
import argparse
import contextlib
import hashlib
import io
import json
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
REPO = Path(__file__).resolve().parents[2]
SCHEMAS = REPO / 'app/schemas/com.dwk.flowmoney.FlowMoneyDatabase'
ROOM = 'databases/flow_money.db'
ROOM_12 = '35b24fdebd9dc684d1c9418e2c1822cc'
USER_TABLES = ('transactions', 'simplefin_profile', 'simplefin_accounts', 'simplefin_ignored_transactions',
               'simplefin_identity_state', 'merchant_rules', 'place_geocodes')
BUDGET_COLUMNS = [('scope', 'TEXT', 1, None, 1), ('category', 'TEXT', 1, None, 2), ('limitCents', 'INTEGER', 1, None, 0)]
# The archive of the --release-upgrade transition.
RELEASE_OLD = ('1.1.8', '124', '422f2e6f5dfd270924d987e62d2586a10e901d0483e702b71c2c5090065db454')
# Every route the rehearsal checks. The first tab is the launch and widget-body destination;
# widget entries are view ids. 'baseline' is the 1.1.8 archive (no widget privacy control).
# 'loaded' is on the first tab only after Room has opened, migrated and answered its first queries.
# From 'release' on, the default 2x2 size has no Add button, so the placed widget is widened first.
NAV = {
    'baseline': {'tabs': ('Overview', 'Transactions', 'Insights'), 'add_button': 'Add transaction',
                 'widget_body': 'widget_amount', 'widget_add': 'widget_add_button', 'widget_privacy': None,
                 'widen_for_add': False, 'loaded': 'Monthly spending'},
    'release': {'tabs': ('Home', 'Activity', 'Budgets', 'Insights'), 'add_button': 'Add transaction',
                'widget_body': 'widget_amount', 'widget_add': 'widget_add_button',
                'widget_privacy': 'widget_privacy_button', 'widen_for_add': True, 'loaded': 'Set a budget'},
}


def require(ok, why):
    if not ok:
        raise RuntimeError(why)


def run(*args):
    return subprocess.check_output(args, timeout=90, text=True).strip()


def adb(*args):
    return run(*ADB, *args)


def shell(command):
    return adb('shell', command)


def require_emulator_serial(serial):
    require(re.fullmatch(r'emulator-[0-9]+', serial), 'expected emulator-PORT serial')


def preflight(serial, avd_name):
    global ADB
    require_emulator_serial(serial)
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


def ui(find, description, timeout=15):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        if '</hierarchy>' in xml:
            root = ET.fromstring(xml[:xml.index('</hierarchy>') + 12])
            found = find(root)
            if found is not None:
                return found
        time.sleep(.5)
    raise RuntimeError('UI missing: ' + description)


def tap(label, package=HOME, resource=False, *, long_press=False, lowest=False):
    def locate(root):
        nodes = [n for n in root.iter('node') if n.get('package') == package]
        if resource:
            matches = [n for n in nodes if n.get('resource-id') == package + ':id/' + label]
        else:
            matches = [n for n in nodes if n.get('text') == label and n.get('class') != 'android.widget.EditText']
            matches = matches or [n for n in nodes if n.get('content-desc') == label]
        if lowest:  # the navigation dock can share its label with a page title
            matches = sorted(matches, key=lambda n: bounds(n)[1])[-1:]
        return matches[0] if len(matches) == 1 else None
    left, top, right, bottom = bounds(ui(locate, label))
    require(0 <= left < right and 0 <= top < bottom, 'invalid bounds: ' + label)
    center = f'{(left+right)//2} {(top+bottom)//2}'
    shell(f'input swipe {center} {center} 900' if long_press else f'input tap {center}')


def bounds(node):
    return tuple(map(int, re.findall(r'-?\d+', node.get('bounds'))))


def labels(node):
    return {node.get('text'), node.get('content-desc')}


def selected(tab, nav):
    def check(root):
        shown = {label for node in root.iter('node') if node.get('package') == PKG and
                 node.get('selected') == 'true' for child in node.iter('node')
                 for label in labels(child) if label in nav['tabs']}
        return True if shown == {tab} else None
    ui(check, tab)


def launch(nav):
    require('Status: ok' in shell('am start -W ' + PKG + '/.MainActivity'), 'launch failed')
    selected(nav['tabs'][0], nav)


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


def widen(nav):
    tap(nav['widget_body'], PKG, True, long_press=True)
    left, top, right, bottom = bounds(ui(
        lambda root: next((node for node in root.iter('node')
                           if node.get('resource-id') == HOME + ':id/widget_resize_right_handle'), None),
        'widget resize handle'))
    width = int(re.findall(r'(\d+)x\d+', shell('wm size'))[-1])
    y = (top + bottom) // 2
    shell(f'input swipe {(left + right) // 2} {y} {width - 20} {y} 900')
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
    # Save can be disabled, or read 'Enter an amount', until the first digit is entered.
    digits = set()
    save = False
    for node in root.iter('node'):
        if node.get('package') != PKG:
            continue
        labels = {node.get(key, '').strip().casefold() for key in ('text', 'content-desc')}
        if labels & {'edit transaction', 'save changes'}:
            return None
        if labels & {'save', 'save expense', 'save transaction', 'enter an amount'}:
            save = True
        if node.get('clickable') == 'true' and node.get('enabled') == 'true':
            for child in node.iter('node'):
                for key in ('text', 'content-desc'):
                    match = re.fullmatch(r'(?:digit )?([0-9])', child.get(key, '').strip(), re.I)
                    if match:
                        digits.add(match[1])
    return True if save and len(digits) == 10 else None


def routes(nav):
    launch(nav)
    tap(nav['tabs'][-1], PKG, lowest=True)
    selected(nav['tabs'][-1], nav)
    home()
    tap(nav['widget_body'], PKG, True)
    selected(nav['tabs'][0], nav)
    home()
    if nav['widen_for_add']:
        widen(nav)
    tap(nav['widget_add'], PKG, True)
    ui(fresh_editor, 'fresh transaction editor with ten keypad digits and Save')


def tab_routes(nav):
    shell('am force-stop ' + PKG)  # discard the editor left open by routes()
    launch(nav)
    for tab in nav['tabs'][1:] + nav['tabs'][:1]:
        tap(tab, PKG, lowest=True)
        selected(tab, nav)
    ui(lambda root: True if any(node.get('package') == PKG and nav['add_button'] in labels(node)
                                for node in root.iter('node')) else None, nav['add_button'])


def wait_until_loaded(nav):
    ui(lambda root: True if any(node.get('package') == PKG and nav['loaded'] in labels(node)
                                for node in root.iter('node')) else None, nav['loaded'], timeout=60)


def widget_state(root, nav):
    """('visible', amount), ('hidden', None), or None for anything else, such as an unavailable widget."""
    nodes = [node for node in root.iter('node') if node.get('package') == PKG]

    def only(name):
        found = [node for node in nodes if node.get('resource-id') == PKG + ':id/' + name]
        return found[0] if len(found) == 1 else None

    amount, privacy = only(nav['widget_body']), only(nav['widget_privacy'])
    if amount is None or privacy is None or privacy.get('clickable') != 'true':
        return None
    text, action = amount.get('text'), privacy.get('content-desc')
    if action == 'Hide amounts' and re.fullmatch(r'\$[\d,]+(\.\d\d)?', text):
        return 'visible', text
    exposed = any(re.search(r'\$\s*\d', label or '') for node in nodes for label in labels(node))
    if (action == 'Show amounts' and text == '••••' and amount.get('content-desc') == 'Amount hidden'
            and not exposed):
        return 'hidden', None
    return None


def widget_privacy(nav):
    home()

    def visible(root):
        state = widget_state(root, nav)
        return state if state and state[0] == 'visible' else None

    before = ui(visible, 'widget amount with a Hide amounts action')
    tap(nav['widget_privacy'], PKG, True)
    ui(lambda root: True if widget_state(root, nav) == ('hidden', None) else None,
       'masked widget amount with a Show amounts action')
    tap(nav['widget_privacy'], PKG, True)
    ui(lambda root: True if widget_state(root, nav) == before else None, 'the same widget amount after revealing')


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
                 'no_backup/penny-marker', 'no_backup/simplefin_access_url.bin', 'no_backup/gemini_api_key.bin'):
        require(files[name], 'missing ' + name)
    # AndroidX ProfileVerifier caches per-APK update time and compilation status, not user data.
    profile = files.pop('files/profileInstalled')
    require(len(profile) == 24 and profile[:4] == b'\0\0\0\1', 'unexpected profile cache')
    stamp = files.pop('files/profileinstaller_profileWrittenFor_lastUpdateTime.dat', None)
    require(stamp is None or stamp == profile[8:16], 'unexpected AndroidX profile install timestamp')
    result = {'uid': uid, 'widget': binding(uid)}
    for name in (ROOM, 'no_backup/androidx.work.workdb'):
        require(files[name], 'missing ' + name)
        result[name] = database(tmp, name, files)
    result.update({k: digest(v) if v is not None else 'directory' for k, v in files.items()})
    return result


def check_fixture(state):
    _, version, _, rows = state[ROOM]
    require(version == 12 and rows['room_master_table'] == [(42, ROOM_12)], 'unexpected Room schema')
    require(all(rows[table] for table in USER_TABLES) and len(rows['transactions']) == 5, 'fixture incomplete')


def release_differences(before, after, identity):
    differences = [name for name in sorted(before.keys() | after.keys())
                   if name != ROOM and before.get(name) != after.get(name)]
    checkpoint, version, schema, rows = before[ROOM]
    new_checkpoint, new_version, new_schema, new_rows = after[ROOM]
    if new_checkpoint != checkpoint:
        differences.append('journal mode')
    if (version, new_version) != (12, 13):
        differences.append(f'user_version {version}->{new_version}')
    added = sorted((entry for entry in new_schema if entry not in schema), key=repr)
    if any(entry not in new_schema for entry in schema) or [entry[:3] for entry in added] != [
            ('index', 'sqlite_autoindex_budget_limits_1', 'budget_limits'),
            ('table', 'budget_limits', 'budget_limits')]:
        differences.append('schema delta')
    else:
        with contextlib.closing(sqlite3.connect(':memory:')) as db:
            db.execute(added[1][3])
            if [column[1:] for column in db.execute('pragma table_info(budget_limits)')] != BUDGET_COLUMNS:
                differences.append('budget_limits columns')
    expected = {**rows, 'room_master_table': [(42, identity)], 'budget_limits': []}
    differences += ['rows of ' + table for table in sorted(expected.keys() | new_rows.keys())
                    if expected.get(table) != new_rows.get(table)]
    return differences


def room_13_identity():
    path = SCHEMAS / '13.json'
    require(path.is_file(), 'missing exported schema ' + str(path))
    schema = json.loads(path.read_text())['database']
    require(schema['version'] == 13, '13.json does not describe version 13')
    return schema['identityHash']


@contextlib.contextmanager
def scratch():
    with tempfile.TemporaryDirectory(prefix='penny-upgrade-', dir=os.environ.get('TMPDIR') or '/tmp') as directory:
        tmp = Path(directory)
        require(tmp.stat().st_mode & 0o777 == 0o700, 'scratch must be private')
        yield tmp


@contextlib.contextmanager
def offline():
    # The seeded credentials are synthetic and must never reach a real service.
    shell('cmd connectivity airplane-mode enable')
    try:
        yield
    finally:
        shell('cmd connectivity airplane-mode disable')


def install_and_seed(tmp, old_apk, old):
    helper = build_probe(tmp)
    require('Success' in adb('install', old_apk), 'archive install')
    uid = installed(old)
    print('archive_sha256=' + old, 'uid=' + uid, flush=True)
    require('Success' in adb('install', helper), 'probe install')
    launch(NAV['baseline'])
    probe('seed', uid)
    launch(NAV['baseline'])
    bind(uid)
    return uid


def replace(uid, new_apk, new, widget):
    require('Success' in adb('install', '-r', new_apk), 'replacement')
    require(installed(new) == uid and binding(uid) == widget, 'replacement identity')


def same_schema(argv):
    parser = argparse.ArgumentParser(prog='scripts/verify-upgrade.sh --same-schema', description=__doc__,
                                     allow_abbrev=False)
    parser.add_argument('--serial', required=True, help='disposable emulator serial (emulator-PORT)')
    parser.add_argument('--avd-name', help='also require this exact AVD name before rooting')
    parser.add_argument('--old-apk', required=True, type=Path, help='archived 1.1.7/123 debug APK at 2b6306a')
    parser.add_argument('--new-apk', required=True, type=Path, help='same-signed non-debuggable replacement APK')
    parser.add_argument('--new-version-name', required=True, help='1.1.8 (1.1.7 for tooling proof only)')
    parser.add_argument('--new-version-code', required=True, help='124 (123 for tooling proof only)')
    args = parser.parse_args(argv)
    name, code = args.new_version_name, args.new_version_code
    require((name, code) in [('1.1.7', '123'), ('1.1.8', '124')], 'unsupported transition')
    preflight(args.serial, args.avd_name)
    old = apk(args.old_apk, '1.1.7', '123', True)
    require(old == '110733bec621f2b289b2278ddf3468dd6484467bff60b535a5428377c73391c6', 'wrong archive')
    new = apk(args.new_apk, name, code, False)
    os.umask(0o077)
    with scratch() as tmp:
        uid = install_and_seed(tmp, args.old_apk, old)
        before = snapshot(tmp, old)
        check_fixture(before)
        replace(uid, args.new_apk, new, before['widget'])
        routes(NAV['baseline'])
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


def release_upgrade(argv):
    parser = argparse.ArgumentParser(prog='scripts/verify-upgrade.sh --release-upgrade', description=__doc__,
                                     allow_abbrev=False)
    parser.add_argument('--self-test', action='store_true', help='negative tests of the checks; no device or APK')
    parser.add_argument('--serial', help='disposable emulator serial (emulator-PORT)')
    parser.add_argument('--avd-name', help='exact AVD name of that emulator')
    parser.add_argument('--old-apk', type=Path, help='archived 1.1.8/124 release APK')
    parser.add_argument('--new-apk', type=Path, help='same-signed non-debuggable replacement APK')
    parser.add_argument('--new-version-name')
    parser.add_argument('--new-version-code')
    parser.add_argument('--output-dir', type=Path, help='new or empty directory outside the repository')
    parser.add_argument('--candidate-nav', choices=NAV, default='release',
                        help="route table of the candidate; 'baseline' is a tooling-only proof")
    args = parser.parse_args(argv)
    if args.self_test:
        self_test()
        return
    missing = ['--' + name.replace('_', '-') for name, value in vars(args).items()
               if name != 'self_test' and value is None]
    if missing:
        parser.error('required: ' + ', '.join(missing))
    name, code = args.new_version_name, args.new_version_code
    old_name, old_code, archive = RELEASE_OLD
    require(code.isdigit() and int(code) > int(old_code), 'candidate versionCode must exceed ' + old_code)
    require_emulator_serial(args.serial)
    output = args.output_dir.resolve()
    require(not output.is_relative_to(REPO), 'output directory must be outside the repository')
    require(not output.exists() or output.is_dir() and not any(output.iterdir()), 'output directory is not empty')
    identity = room_13_identity()

    preflight(args.serial, args.avd_name)
    require(shell('getprop ro.build.version.sdk') == '35' and shell('getprop ro.product.cpu.abi') == 'arm64-v8a',
            'need an API 35 arm64 emulator')
    require(HOME + '/' in shell('cmd package resolve-activity --brief -a android.intent.action.MAIN '
                                '-c android.intent.category.HOME'), 'Pixel Launcher is not the home app')
    old = apk(args.old_apk, old_name, old_code, False)
    require(old == archive, 'wrong archive')
    new = apk(args.new_apk, name, code, False)
    os.umask(0o077)
    output.mkdir(mode=0o700, parents=True, exist_ok=True)
    output.chmod(0o700)
    nav = NAV[args.candidate_nav]
    with scratch() as tmp, offline():
        uid = install_and_seed(tmp, args.old_apk, old)
        routes(NAV['baseline'])
        before = snapshot(tmp, old)
        check_fixture(before)
        replace(uid, args.new_apk, new, before['widget'])
        launch(nav)
        wait_until_loaded(nav)
        probe('verify', uid)
        after = snapshot(tmp, new)
        differences = release_differences(before, after, identity)
        require(not differences, 'fingerprint mismatch: ' + ', '.join(differences))
        routes(nav)
        tab_routes(nav)
        if nav['widget_privacy']:
            widget_privacy(nav)
        require(binding(uid) == before['widget'], 'widget binding changed')
    widget_id, widget_host = before['widget']
    fingerprint = digest(repr(sorted(before.items())).encode())
    result = f'''PASS
scope={'release' if args.candidate_nav == 'release' else 'tooling-only'}
transition={old_name}/{old_code}->{name}/{code}
candidate_sha256={new}
db_user_version=12->13
room_identity={identity}
schema_delta=table:budget_limits(empty),index:sqlite_autoindex_budget_limits_1
sqlite_quick_check=ok
canonical_fingerprint=matched:{fingerprint}
uid=preserved:{uid}
widget_binding=preserved:id={widget_id},{widget_host}
widget_routes={nav['tabs'][0].lower()},add_transaction
app_routes={','.join(tab.lower() for tab in nav['tabs'])}
widget_privacy={'hidden,revealed' if nav['widget_privacy'] else 'not-applicable'}
simplefin_credential=decrypt-verified
gemini_credential=decrypt-verified
'''
    report = output / 'result.txt'
    report.touch(mode=0o600, exist_ok=False)
    report.write_text(result)
    print(result, end='')


def self_test():
    identity = 'new-identity'
    budget = 'CREATE TABLE budget_limits (scope TEXT NOT NULL, category TEXT NOT NULL, ' \
             'limitCents INTEGER NOT NULL, PRIMARY KEY(scope, category))'
    migration = [budget, f"UPDATE room_master_table SET identity_hash='{identity}'", 'PRAGMA user_version=13']

    def state(tmp, statements):
        path = tmp / 'seed.db'
        path.unlink(missing_ok=True)
        with contextlib.closing(sqlite3.connect(path, isolation_level=None)) as db:
            for statement in ['CREATE TABLE transactions (id TEXT PRIMARY KEY, note TEXT)',
                              "INSERT INTO transactions VALUES('synthetic','memo')",
                              'CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)',
                              "INSERT INTO room_master_table VALUES(42,'old-identity')",
                              'PRAGMA user_version=12', *statements]:
                db.execute(statement)
        contents = {ROOM: path.read_bytes()}
        path.unlink()
        return {'uid': '10001', 'widget': ('1', 'host'), 'shared_prefs/a.xml': 'a', 'no_backup/blob.bin': 'b',
                ROOM: database(tmp, ROOM, contents)}

    def budget_as(old, new):
        return [budget.replace(old, new), *migration[1:]]

    with scratch() as tmp:
        before = state(tmp, [])
        good = state(tmp, migration)
        require(release_differences(before, good, identity) == [], 'self-test: exact migration rejected')
        cases = {
            'changed row': state(tmp, migration + ["UPDATE transactions SET note='changed'"]),
            'deleted row': state(tmp, migration + ['DELETE FROM transactions']),
            'extra table': state(tmp, migration + ['CREATE TABLE extra (id TEXT)']),
            'extra column': state(tmp, migration + ['ALTER TABLE transactions ADD COLUMN extra TEXT']),
            'extra index': state(tmp, migration + ['CREATE INDEX extra ON transactions(note)']),
            'dropped table': state(tmp, migration + ['DROP TABLE transactions']),
            'no migration': before,
            'missing budget table': state(tmp, migration[1:]),
            'seeded budget': state(tmp, migration + ["INSERT INTO budget_limits VALUES('overall','',1)"]),
            'nullable limit': state(tmp, budget_as('limitCents INTEGER NOT NULL', 'limitCents INTEGER')),
            'wrong limit type': state(tmp, budget_as('limitCents INTEGER', 'limitCents TEXT')),
            'wrong primary key': state(tmp, budget_as('(scope, category)', '(category, scope)')),
            'extra budget column': state(tmp, budget_as('PRIMARY KEY', 'extra TEXT, PRIMARY KEY')),
            'wrong identity': state(tmp, migration + ["UPDATE room_master_table SET identity_hash='other'"]),
            'wrong version': state(tmp, migration + ['PRAGMA user_version=14']),
            'changed preference': {**good, 'shared_prefs/a.xml': 'changed'},
            'new preference': {**good, 'shared_prefs/new.xml': 'new'},
            'lost credential': {key: value for key, value in good.items() if key != 'no_backup/blob.bin'},
            'changed uid': {**good, 'uid': '10002'},
            'changed widget': {**good, 'widget': ('2', 'host')},
        }
        for case, after in cases.items():
            require(release_differences(before, after, identity), 'self-test: accepted ' + case)
            print('SELF-TEST PASS: rejects ' + case)

    def hierarchy(amount, spoken, action, other='', clickable='true'):
        return ET.fromstring(f'''<hierarchy>
            <node package="{PKG}" resource-id="{PKG}:id/widget_amount" text="{amount}" content-desc="{spoken}"/>
            <node package="{PKG}" resource-id="{PKG}:id/widget_count" text="{other}" content-desc=""/>
            <node package="{PKG}" resource-id="{PKG}:id/widget_privacy_button" text="" content-desc="{action}"
                clickable="{clickable}"/>
        </hierarchy>''')

    masked = ('••••', 'Amount hidden')
    states = {
        'visible amount': (hierarchy('$12', '$12.34', 'Hide amounts'), ('visible', '$12')),
        'masked amount': (hierarchy(*masked, 'Show amounts', 'Amounts hidden'), ('hidden', None)),
        'unavailable widget': (hierarchy('Unavailable', 'Unavailable', 'Show amounts', 'Open Penny'), None),
        'masked amount beside an exposed one': (hierarchy(*masked, 'Show amounts', '$1.00 a day'), None),
        'spoken amount behind the mask': (hierarchy('••••', '$12.34', 'Show amounts'), None),
        'mask without a reveal action': (hierarchy(*masked, 'Hide amounts'), None),
        'mask with a dead reveal action': (hierarchy(*masked, 'Show amounts', clickable='false'), None),
        'missing widget': (ET.fromstring('<hierarchy/>'), None),
    }
    for case, (root, expected) in states.items():
        require(widget_state(root, NAV['release']) == expected, 'self-test: widget privacy, ' + case)
        print('SELF-TEST PASS: widget privacy, ' + case)


def main():
    if sys.argv[1:2] == ['--release-upgrade']:
        release_upgrade(sys.argv[2:])
    else:
        same_schema(sys.argv[1:])


if __name__ == '__main__':
    try:
        main()
    except Exception as error:
        sys.exit('BLOCKED: ' + str(error))
