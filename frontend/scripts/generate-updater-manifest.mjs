import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const PLACEHOLDER_PATTERNS = [
  /CONFIGURE_TAURI_UPDATER_PUBLIC_KEY/i,
  /REPLACE_ME/i,
  /PLACEHOLDER/i,
  /YOUR_PUBLIC_KEY/i,
  /CHANGE_ME/i,
  /TODO/i,
];

export function validateUpdaterPubkey(pubkey) {
  if (typeof pubkey !== 'string' || !pubkey.trim()) {
    throw new Error('Tauri updater public key (plugins.updater.pubkey) is missing or empty.');
  }
  const trimmed = pubkey.trim();
  for (const pattern of PLACEHOLDER_PATTERNS) {
    if (pattern.test(trimmed)) {
      throw new Error(
        'Tauri updater public key (plugins.updater.pubkey) is still a placeholder. Run `npx tauri signer generate` and set the real public key in frontend/src-tauri/tauri.conf.json.',
      );
    }
  }
  if (!/^[A-Za-z0-9+/=_-]{16,}$/.test(trimmed)) {
    throw new Error('Tauri updater public key does not appear to be a valid base64 minisign key.');
  }
  return trimmed;
}

export function validateTauriConfigUpdater(tauriConfPath) {
  const raw = fs.readFileSync(tauriConfPath, 'utf8');
  const parsed = JSON.parse(raw);
  const version = parsed?.version;
  if (typeof version !== 'string' || !version.trim()) {
    throw new Error('tauri.conf.json is missing a valid version.');
  }
  const endpoints = parsed?.plugins?.updater?.endpoints;
  if (!Array.isArray(endpoints) || endpoints.length === 0) {
    throw new Error('tauri.conf.json is missing plugins.updater.endpoints.');
  }
  for (const ep of endpoints) {
    const u = new URL(ep);
    if (u.protocol !== 'https:') {
      throw new Error(`Updater endpoint must use https:// (got ${ep}).`);
    }
  }
  const pubkey = validateUpdaterPubkey(parsed?.plugins?.updater?.pubkey);
  return { version: version.trim(), endpoints, pubkey };
}

export function buildReleaseAssetUrl({ repository, tag, installerFileName }) {
  if (typeof repository !== 'string' || !/^[^/\s]+\/[^/\s]+$/.test(repository.trim())) {
    throw new Error(`Invalid GitHub repository slug: "${repository ?? ''}".`);
  }
  if (typeof tag !== 'string' || !tag.trim()) {
    throw new Error('Release tag is required to construct updater download URL.');
  }
  if (typeof installerFileName !== 'string' || !installerFileName.trim()) {
    throw new Error('Installer file name is required to construct updater download URL.');
  }
  const cleanName = path.basename(installerFileName.trim());
  const url = `https://github.com/${repository.trim()}/releases/download/${encodeURIComponent(tag.trim())}/${encodeURIComponent(cleanName)}`;
  return validateDownloadUrl(url);
}

export function validateDownloadUrl(downloadUrl) {
  if (typeof downloadUrl !== 'string' || !downloadUrl.trim()) {
    throw new Error('Updater download URL is required.');
  }
  let parsed;
  try {
    parsed = new URL(downloadUrl.trim());
  } catch {
    throw new Error(`Invalid updater download URL: "${downloadUrl}".`);
  }
  if (parsed.protocol !== 'https:') {
    throw new Error(`Updater download URL must use https:// (got "${parsed.protocol}").`);
  }
  for (const pattern of PLACEHOLDER_PATTERNS) {
    if (pattern.test(parsed.href)) {
      throw new Error(`Updater download URL contains a placeholder: "${parsed.href}".`);
    }
  }
  return parsed.toString();
}

export function generateUpdaterManifest({
  version,
  notes,
  pubDate,
  installerPath,
  signaturePath,
  downloadUrl,
}) {
  if (typeof version !== 'string' || !version.trim()) {
    throw new Error('Release version is required.');
  }
  const normalizedVersion = version.trim().replace(/^v/i, '');
  if (!/^\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?$/.test(normalizedVersion)) {
    throw new Error(`Invalid semantic version for updater manifest: "${version}".`);
  }

  if (!installerPath || !fs.existsSync(installerPath)) {
    throw new Error(`NSIS installer artifact not found: "${installerPath ?? ''}".`);
  }
  const installerStat = fs.statSync(installerPath);
  if (!installerStat.isFile() || installerStat.size <= 0) {
    throw new Error(`NSIS installer artifact is empty or not a file: "${installerPath}".`);
  }

  if (!signaturePath || !fs.existsSync(signaturePath)) {
    throw new Error(`Updater signature (.sig) artifact not found: "${signaturePath ?? ''}".`);
  }
  const signature = fs.readFileSync(signaturePath, 'utf8').trim();
  if (!signature) {
    throw new Error(`Updater signature (.sig) file is empty: "${signaturePath}".`);
  }
  for (const pattern of PLACEHOLDER_PATTERNS) {
    if (pattern.test(signature)) {
      throw new Error('Updater signature contains a placeholder value.');
    }
  }

  const validatedUrl = validateDownloadUrl(downloadUrl);
  const parsedDate = pubDate ? new Date(pubDate) : new Date();
  if (Number.isNaN(parsedDate.getTime())) {
    throw new Error(`Invalid publication timestamp: "${pubDate}".`);
  }
  const isoPubDate = parsedDate.toISOString().replace(/\.\d{3}Z$/, 'Z');

  return {
    version: normalizedVersion,
    notes: typeof notes === 'string' && notes.trim() ? notes.trim() : `LearnForge Desktop v${normalizedVersion}`,
    pub_date: isoPubDate,
    platforms: {
      'windows-x86_64': {
        signature,
        url: validatedUrl,
      },
    },
  };
}

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    if (token.startsWith('--')) {
      const key = token.slice(2);
      const next = argv[i + 1];
      if (!next || next.startsWith('--')) {
        args[key] = true;
      } else {
        args[key] = next;
        i += 1;
      }
    }
  }
  return args;
}

function runCli() {
  const args = parseArgs(process.argv.slice(2));
  if (args['check-pubkey']) {
    const confPath = typeof args['check-pubkey'] === 'string' ? args['check-pubkey'] : args['tauri-conf'];
    const result = validateTauriConfigUpdater(confPath);
    console.log(`Validated Tauri updater config for version ${result.version}.`);
    return;
  }

  if (args['tauri-conf']) {
    validateTauriConfigUpdater(args['tauri-conf']);
  }

  const installerPath = args.installer;
  const signaturePath = args.sig;
  const repository = args.repo;
  const tag = args.tag;
  const version = args.version;
  const notes = args.notes ?? '';
  const outputPath = args.output;
  const downloadUrl =
    args.url ||
    buildReleaseAssetUrl({
      repository,
      tag,
      installerFileName: path.basename(installerPath ?? ''),
    });

  const manifest = generateUpdaterManifest({
    version,
    notes,
    pubDate: args['pub-date'],
    installerPath,
    signaturePath,
    downloadUrl,
  });

  if (!outputPath) {
    throw new Error('--output path is required.');
  }
  fs.mkdirSync(path.dirname(outputPath), { recursive: true });
  fs.writeFileSync(outputPath, `${JSON.stringify(manifest, null, 2)}\n`, 'utf8');
  console.log(`Generated Tauri updater manifest at ${outputPath} for version ${manifest.version}.`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    runCli();
  } catch (err) {
    console.error(err instanceof Error ? err.message : String(err));
    process.exit(1);
  }
}
