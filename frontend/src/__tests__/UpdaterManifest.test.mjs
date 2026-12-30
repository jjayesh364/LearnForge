// @vitest-environment node
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  buildReleaseAssetUrl,
  generateUpdaterManifest,
  validateTauriConfigUpdater,
  validateUpdaterPubkey,
} from '../../scripts/generate-updater-manifest.mjs';

const { describe, it } = process.env.VITEST
  ? await import('vitest')
  : await import('node:test');

const currentDir = path.dirname(fileURLToPath(import.meta.url));

function createTempDir() {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'learnforge-updater-test-'));
}

describe('Tauri v2 Updater Manifest Generation & Pubkey Validation', () => {
  it('generates valid Tauri v2 latest.json metadata from installer and .sig fixtures', () => {
    const dir = createTempDir();
    try {
      const installerPath = path.join(dir, 'LearnForge_1.2.0_x64-setup.exe');
      const sigPath = path.join(dir, 'LearnForge_1.2.0_x64-setup.exe.sig');
      fs.writeFileSync(installerPath, 'MZ-fake-nsis-binary');
      const sampleSig =
        'dW50cnVzdGVkIGNvbW1lbnQ6IG1pbmlzaWduIHB1YmxpYyBrZXk6IDEyMzQ1Njc4OTBBQkNERUYKUldRV1hZWjEyMzQ1Njc4OTBBQkNERUZHSElKS0xNTk9QUVJTVFVWV1hZWg==';
      fs.writeFileSync(sigPath, `${sampleSig}\n`);

      const downloadUrl = buildReleaseAssetUrl({
        repository: 'jjayesh364/LearnForge',
        tag: 'v1.2.0',
        installerFileName: path.basename(installerPath),
      });

      const manifest = generateUpdaterManifest({
        version: '1.2.0',
        notes: 'LearnForge Desktop v1.2.0',
        pubDate: '2026-12-30T12:00:00.000Z',
        installerPath,
        signaturePath: sigPath,
        downloadUrl,
      });

      assert.deepEqual(manifest, {
        version: '1.2.0',
        notes: 'LearnForge Desktop v1.2.0',
        pub_date: '2026-12-30T12:00:00Z',
        platforms: {
          'windows-x86_64': {
            signature: sampleSig,
            url: 'https://github.com/jjayesh364/LearnForge/releases/download/v1.2.0/LearnForge_1.2.0_x64-setup.exe',
          },
        },
      });
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });

  it('fails when signature file is missing or empty', () => {
    const dir = createTempDir();
    try {
      const installerPath = path.join(dir, 'LearnForge_1.2.0_x64-setup.exe');
      fs.writeFileSync(installerPath, 'MZ-fake-nsis-binary');

      assert.throws(
        () =>
          generateUpdaterManifest({
            version: '1.2.0',
            notes: 'Release',
            installerPath,
            signaturePath: path.join(dir, 'missing.exe.sig'),
            downloadUrl:
              'https://github.com/jjayesh364/LearnForge/releases/download/v1.2.0/LearnForge_1.2.0_x64-setup.exe',
          }),
        /signature/i,
      );
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });

  it('fails when installer file is missing', () => {
    const dir = createTempDir();
    try {
      const sigPath = path.join(dir, 'LearnForge_1.2.0_x64-setup.exe.sig');
      fs.writeFileSync(sigPath, 'dW50cnVzdGVkIGNvbW1lbnQ6IHNhbXBsZQ==');

      assert.throws(
        () =>
          generateUpdaterManifest({
            version: '1.2.0',
            notes: 'Release',
            installerPath: path.join(dir, 'missing.exe'),
            signaturePath: sigPath,
            downloadUrl:
              'https://github.com/jjayesh364/LearnForge/releases/download/v1.2.0/LearnForge_1.2.0_x64-setup.exe',
          }),
        /installer/i,
      );
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });

  it('fails when download URL is invalid, non-HTTPS, or contains a placeholder', () => {
    const dir = createTempDir();
    try {
      const installerPath = path.join(dir, 'LearnForge_1.2.0_x64-setup.exe');
      const sigPath = path.join(dir, 'LearnForge_1.2.0_x64-setup.exe.sig');
      fs.writeFileSync(installerPath, 'MZ-fake-nsis-binary');
      fs.writeFileSync(sigPath, 'dW50cnVzdGVkIGNvbW1lbnQ6IHNhbXBsZQ==');

      for (const badUrl of [
        'not-a-url',
        'http://github.com/jjayesh364/LearnForge/releases/download/v1.2.0/app.exe',
        'https://github.com/jjayesh364/LearnForge/releases/download/PLACEHOLDER/app.exe',
      ]) {
        assert.throws(() =>
          generateUpdaterManifest({
            version: '1.2.0',
            notes: 'Release',
            installerPath,
            signaturePath: sigPath,
            downloadUrl: badUrl,
          }),
        );
      }
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });

  it('accepts the configured public key and rejects placeholder keys', () => {
    const tauriConfPath = path.resolve(currentDir, '../../src-tauri/tauri.conf.json');
    const tauriConf = JSON.parse(fs.readFileSync(tauriConfPath, 'utf8'));
    const validated = validateTauriConfigUpdater(tauriConfPath);
    assert.deepEqual(validated.endpoints, [
      'https://github.com/jjayesh364/LearnForge/releases/latest/download/latest.json',
    ]);
    assert.equal(validated.pubkey, tauriConf.plugins?.updater?.pubkey);
    assert.throws(
      () => validateUpdaterPubkey('CONFIGURE_TAURI_UPDATER_PUBLIC_KEY'),
      /placeholder/i,
    );
    const samplePubkey = 'dW50cnVzdGVkIGNvbW1lbnQ6IG1pbmlzaWduIHB1YmxpYyBrZXk6IDEyMzQ1Njc4OTBBQkNERUY=';
    assert.equal(validateUpdaterPubkey(samplePubkey), samplePubkey);
  });
});
