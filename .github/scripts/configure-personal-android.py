#!/usr/bin/env python3
"""Prepare the CI checkout without printing or committing build credentials."""
import json
import os
from pathlib import Path
import re


PACKAGE_BASE = 'org.personal.telegram'
APPLICATION_ID = PACKAGE_BASE + '.web'


def require(name, pattern):
    value = os.environ.get(name, '')
    if not re.fullmatch(pattern, value):
        raise SystemExit(f'Missing or invalid {name}.')
    return value


def replace_field(source, kind, field, java_value):
    pattern = rf'(public static {kind} {field} = )[^;]+;'
    updated, count = re.subn(pattern, lambda m: m[1] + java_value + ';', source)
    if count != 1:
        raise SystemExit(f'Expected one {field} declaration in BuildVars.java.')
    return updated


def isolate_contacts(root):
    # Isolate the authenticator, sync adapter and contact deep links as a set.
    project = root / 'TMessagesProj/src/main'
    java = project / 'java/org/telegram'
    paths = (
        project / 'AndroidManifest.xml',
        *(project / f'res/xml/{name}.xml' for name in ('auth', 'auth_menu', 'sync_contacts', 'contacts')),
        java / 'messenger/ContactsController.java',
        java / 'ui/LaunchActivity.java',
    )
    pattern = re.compile(r'org\.telegram\.messenger(?=\.(?:OPEN_ACCOUNT|android\.(?:profile|call))\b|\")')
    for path in paths:
        source = path.read_text(encoding='utf-8')
        updated, count = pattern.subn(APPLICATION_ID, source)
        if not count:
            raise SystemExit(f'Expected contact integration identifiers in {path.name}.')
        path.write_text(updated, encoding='utf-8')


def main():
    api_id = require('TELEGRAM_API_ID', r'[1-9][0-9]{0,9}')
    if int(api_id) > 2147483647:
        raise SystemExit('TELEGRAM_API_ID is out of range.')
    api_hash = require('TELEGRAM_API_HASH', r'[0-9a-fA-F]{32}')

    firebase = os.environ.get('PERSONAL_FIREBASE_JSON', '')
    if firebase:
        try:
            config = json.loads(firebase)
            matches = [client for client in config['client'] if
                       client['client_info']['android_client_info']['package_name'] == APPLICATION_ID]
        except (KeyError, TypeError, json.JSONDecodeError):
            raise SystemExit('PERSONAL_FIREBASE_JSON has an invalid Firebase configuration.') from None
        if len(matches) != 1:
            raise SystemExit(f'Firebase Android app must use package {APPLICATION_ID}.')

    root = Path(__file__).resolve().parents[2]
    path = root / 'TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java'
    source = path.read_text(encoding='utf-8')
    source = replace_field(source, 'int', 'APP_ID', api_id)
    source = replace_field(source, 'String', 'APP_HASH', json.dumps(api_hash))
    for field in ('CHECK_UPDATES', 'SUPPORTS_PASSKEYS', 'SUPPORTS_FPNV'):
        source = replace_field(source, 'boolean', field, 'false')
    for field in ('SAFETYNET_KEY', 'GOOGLE_AUTH_CLIENT_ID'):
        source = replace_field(source, 'String', field, '""')
    path.write_text(source, encoding='utf-8')
    isolate_contacts(root)

    if firebase:
        path = root / 'TMessagesProj_AppStandalone/src/standalone/google-services.json'
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(firebase, encoding='utf-8')


if __name__ == '__main__':
    main()
