const ITERATIONS = 250_000;
const ATTACHMENT_MAGIC = new TextEncoder().encode('chat-diary-attachment-v1\n');

function decodeBase64(value: string): Uint8Array {
  const binary = atob(value);
  return Uint8Array.from(binary, char => char.charCodeAt(0));
}
function encodeKey(value: string): Uint8Array {
  return new TextEncoder().encode(value.trim());
}
async function deriveKey(recoveryKey: string, salt: Uint8Array): Promise<CryptoKey> {
  const material = await crypto.subtle.importKey('raw', encodeKey(recoveryKey), 'PBKDF2', false, ['deriveKey']);
  return crypto.subtle.deriveKey(
    { name: 'PBKDF2', hash: 'SHA-256', salt, iterations: ITERATIONS },
    material, { name: 'AES-GCM', length: 256 }, false, ['decrypt']
  );
}
async function keyHash(recoveryKey: string): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', encodeKey(recoveryKey)));
  return Array.from(digest, byte => byte.toString(16).padStart(2, '0')).join('');
}
export async function decryptLegacyDatabaseSnapshot(payloadBytes: Uint8Array, recoveryKey: string): Promise<Uint8Array> {
  let payload: any;
  try { payload = JSON.parse(new TextDecoder().decode(payloadBytes)); }
  catch { throw new Error('这不是可识别的 Islet 加密日记快照。'); }
  if (payload?.type !== 'chat-diary-db' || payload?.version !== 1 || payload?.algorithm !== 'AES-GCM') {
    throw new Error('不支持的 Islet 日记快照格式。');
  }
  if (payload?.kdf?.name !== 'PBKDF2-SHA-256' || payload?.kdf?.iterations !== ITERATIONS) {
    throw new Error('旧日记使用了不支持的密钥派生参数。');
  }
  if (await keyHash(recoveryKey) !== payload.keyHash) throw new Error('恢复密钥不正确。');
  try {
    const key = await deriveKey(recoveryKey, decodeBase64(payload.kdf.salt));
    const plain = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: decodeBase64(payload.iv) }, key, decodeBase64(payload.ciphertext)
    );
    return new Uint8Array(plain);
  } catch {
    throw new Error('旧日记解密失败，原文件未被修改。');
  }
}
export async function decryptLegacyAttachment(blob: Blob, recoveryKey: string, mimeType: string): Promise<Blob> {
  const bytes = new Uint8Array(await blob.arrayBuffer());
  if (ATTACHMENT_MAGIC.some((value, index) => bytes[index] !== value) || bytes.length < ATTACHMENT_MAGIC.length + 4) {
    return new Blob([bytes], { type: mimeType });
  }
  const offset = ATTACHMENT_MAGIC.length;
  const headerLength = bytes[offset] * 0x1000000 + (bytes[offset + 1] << 16) + (bytes[offset + 2] << 8) + bytes[offset + 3];
  const start = offset + 4, end = start + headerLength;
  if (end > bytes.length) throw new Error('旧附件加密头损坏。');
  let header: any;
  try { header = JSON.parse(new TextDecoder().decode(bytes.slice(start, end))); }
  catch { throw new Error('旧附件加密信息无法读取。'); }
  if (header?.type !== 'chat-diary-attachment' || header?.version !== 1 || header?.algorithm !== 'AES-GCM' ||
      header?.kdf?.name !== 'PBKDF2-SHA-256' || header?.kdf?.iterations !== ITERATIONS) {
    throw new Error('不支持的旧附件加密格式。');
  }
  if (await keyHash(recoveryKey) !== header.keyHash) throw new Error('恢复密钥不正确。');
  try {
    const key = await deriveKey(recoveryKey, decodeBase64(header.kdf.salt));
    const plain = await crypto.subtle.decrypt(
      { name: 'AES-GCM', iv: decodeBase64(header.iv) }, key, bytes.slice(end)
    );
    return new Blob([plain], { type: mimeType });
  } catch {
    throw new Error('旧附件解密失败。');
  }
}
