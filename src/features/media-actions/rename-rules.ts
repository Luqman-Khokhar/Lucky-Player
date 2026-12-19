import type { MediaKind } from '@modules/vlc-player';

/** Same allow-lists and rules as the native renameMedia; keep both in step. */
export const VIDEO_EXTENSIONS: readonly string[] = ['mp4', 'mkv', 'avi', 'mov', 'webm', '3gp', 'm4v', 'ts', 'flv', 'wmv', 'mpg', 'mpeg'];
export const AUDIO_EXTENSIONS: readonly string[] = ['mp3', 'm4a', 'aac', 'flac', 'wav', 'ogg', 'opus', 'wma', 'amr', 'mid'];

const MAX_NAME_BYTES = 255;
const FORBIDDEN_CHARS = '/\\:*?"<>|';

export function allowedExtensions(kind: MediaKind): readonly string[] {
  return kind === 'video' ? VIDEO_EXTENSIONS : AUDIO_EXTENSIONS;
}

/** Splits "a.b.mp4" into "a.b" and "mp4". A name without an extension (or only a leading dot) has an empty one. */
export function splitFileName(name: string): { base: string; extension: string } {
  const dot = name.lastIndexOf('.');
  if (dot <= 0 || dot === name.length - 1) return { base: name, extension: '' };
  return { base: name.slice(0, dot), extension: name.slice(dot + 1) };
}

function utf8Length(text: string): number {
  let bytes = 0;
  for (const char of text) {
    const code = char.codePointAt(0) ?? 0;
    bytes += code < 0x80 ? 1 : code < 0x800 ? 2 : code < 0x10000 ? 3 : 4;
  }
  return bytes;
}

function hasControlChar(text: string): boolean {
  for (let index = 0; index < text.length; index++) {
    const code = text.charCodeAt(index);
    if (code < 0x20 || code === 0x7f) return true;
  }
  return false;
}

export type RenameCheck = { ok: true; base: string; extension: string } | { ok: false; field: 'name' | 'extension'; message: string };

/** Validates the two fields the way the native side will. `extension` is without the dot. */
export function validateRename(kind: MediaKind, rawBase: string, rawExtension: string): RenameCheck {
  const base = rawBase.trim();
  const extension = rawExtension.trim().toLowerCase();
  if (!base) return { ok: false, field: 'name', message: 'Enter a name.' };
  if (hasControlChar(base)) return { ok: false, field: 'name', message: 'The name has characters that are not allowed.' };
  for (const char of base) {
    if (FORBIDDEN_CHARS.includes(char)) {
      return { ok: false, field: 'name', message: `A name cannot contain ${FORBIDDEN_CHARS.split('').join(' ')}` };
    }
  }
  if (base === '.' || base === '..') return { ok: false, field: 'name', message: 'Choose a different name.' };
  if (base.startsWith('.')) return { ok: false, field: 'name', message: 'A name cannot start with a dot.' };
  if (base.endsWith('.')) return { ok: false, field: 'name', message: 'A name cannot end with a dot.' };
  if (!allowedExtensions(kind).includes(extension)) {
    return { ok: false, field: 'extension', message: `Use one of: ${allowedExtensions(kind).join(', ')}.` };
  }
  if (utf8Length(`${base}.${extension}`) > MAX_NAME_BYTES) {
    return { ok: false, field: 'name', message: 'The name is too long.' };
  }
  return { ok: true, base, extension };
}
