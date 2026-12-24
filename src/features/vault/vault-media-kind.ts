export type VaultMediaKind = 'image' | 'video' | 'audio';

/** What the vault can show itself. Null for documents and anything else. */
export function mediaKind(mimeType: string): VaultMediaKind | null {
  if (mimeType.startsWith('image/')) return 'image';
  if (mimeType.startsWith('video/')) return 'video';
  if (mimeType.startsWith('audio/')) return 'audio';
  return null;
}
