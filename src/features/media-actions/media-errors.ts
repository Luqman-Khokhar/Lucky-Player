import { MediaOpError } from '@modules/vlc-player';

/** User-facing text for a native media operation failure. */
export function mediaErrorMessage(error: unknown, fallback: string): string {
  if (!(error instanceof MediaOpError)) return fallback;
  switch (error.code) {
    case 'ERR_NAME_EXISTS':
      return 'A file with that name already exists in this folder.';
    case 'ERR_NAME_INVALID':
      return 'That name is not allowed.';
    case 'ERR_EXT_NOT_ALLOWED':
      return 'That file type is not allowed.';
    case 'ERR_PERMISSION_DENIED':
      return 'Permission was not granted.';
    case 'ERR_NOT_FOUND':
      return 'The file no longer exists.';
    case 'ERR_READ_ONLY':
      return 'This file is read-only.';
    case 'ERR_UNSUPPORTED':
      return 'This is not supported on this phone.';
    case 'ERR_IN_PROGRESS':
      return 'Another change is still running.';
    case 'ERR_TOO_MANY':
      return 'Too many files at once.';
    default:
      return fallback;
  }
}
