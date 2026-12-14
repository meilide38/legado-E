export interface JpegSegment {
  marker: number;
  start: number;
  end: number;
  payloadStart: number;
  payloadEnd: number;
}

const SOI = 0xffd8;
const SOS = 0xffda;
const EOI = 0xffd9;

export async function readBytes(blob: Blob, start = 0, end = blob.size): Promise<Uint8Array> {
  return new Uint8Array(await blob.slice(start, end).arrayBuffer());
}

export async function readJpegSegments(blob: Blob): Promise<JpegSegment[]> {
  const bytes = await readBytes(blob);
  if (bytes.length < 2 || readUint16(bytes, 0) !== SOI) return [];

  const segments: JpegSegment[] = [];
  let offset = 2;
  while (offset + 4 <= bytes.length) {
    if (bytes[offset] !== 0xff) break;
    const marker = readUint16(bytes, offset);
    if (marker === SOS || marker === EOI) break;
    const length = readUint16(bytes, offset + 2);
    if (length < 2) break;
    const end = offset + 2 + length;
    if (end > bytes.length) break;
    segments.push({
      marker,
      start: offset,
      end,
      payloadStart: offset + 4,
      payloadEnd: end,
    });
    offset = end;
  }
  return segments;
}

export async function insertApp1AfterSoi(jpeg: Blob, payload: Uint8Array): Promise<Blob> {
  if (payload.length > 0xffff - 2) {
    throw new Error('XMP payload is too large for JPEG APP1.');
  }
  const header = new Uint8Array(4);
  header[0] = 0xff;
  header[1] = 0xe1;
  const length = payload.length + 2;
  header[2] = (length >>> 8) & 0xff;
  header[3] = length & 0xff;
  return new Blob([jpeg.slice(0, 2), header, payload, jpeg.slice(2)], {
    type: jpeg.type || 'image/jpeg',
  });
}

export function readUint16(bytes: Uint8Array, offset: number): number {
  return (bytes[offset] << 8) | bytes[offset + 1];
}



const FTYP = 0x66747970;
const MAX_TAIL_SCAN = 8 * 1024 * 1024;

export async function findMp4StartFromTail(blob: Blob): Promise<number | undefined> {
  const start = Math.max(0, blob.size - MAX_TAIL_SCAN);
  const bytes = await readBytes(blob, start, blob.size);
  for (let index = 4; index <= bytes.length - 4; index++) {
    if (readUint32(bytes, index) !== FTYP) continue;
    const boxStart = index - 4;
    const size = readUint32(bytes, boxStart);
    if (size < 8 || boxStart + size > bytes.length) continue;
    return start + boxStart;
  }
  return undefined;
}

export function startsWithFtyp(bytes: Uint8Array): boolean {
  return bytes.length >= 8 && readUint32(bytes, 4) === FTYP;
}

function readUint32(bytes: Uint8Array, offset: number): number {
  return (
    bytes[offset] * 0x1000000 +
    ((bytes[offset + 1] << 16) | (bytes[offset + 2] << 8) | bytes[offset + 3])
  );
}



const APP1 = 0xffe1;
const XMP_HEADER = 'http://ns.adobe.com/xap/1.0/\0';
const textDecoder = new TextDecoder();
const textEncoder = new TextEncoder();

export async function readXmpPackets(jpeg: Blob): Promise<string[]> {
  const segments = await readJpegSegments(jpeg);
  const packets: string[] = [];
  for (const segment of segments) {
    if (segment.marker !== APP1) continue;
    const payload = await readBytes(jpeg, segment.payloadStart, segment.payloadEnd);
    const header = textDecoder.decode(payload.slice(0, XMP_HEADER.length));
    if (header !== XMP_HEADER) continue;
    packets.push(textDecoder.decode(payload.slice(XMP_HEADER.length)));
  }
  return packets;
}

export function hasMotionPhotoMarker(xmp: string): boolean {
  return (
    /\b(?:GCamera|Camera):MotionPhoto\s*=\s*["']1["']/.test(xmp) ||
    /\b(?:GCamera|Camera):MicroVideo\s*=\s*["']1["']/.test(xmp) ||
    hasContainerMotionVideoItem(xmp)
  );
}

export function readMicroVideoOffset(xmp: string): number | undefined {
  const match = xmp.match(/\b(?:GCamera|Camera):MicroVideoOffset\s*=\s*["'](\d+)["']/);
  if (!match) return undefined;
  const value = Number(match[1]);
  return Number.isSafeInteger(value) && value > 0 ? value : undefined;
}

export interface ContainerMotionVideoSegment {
  offsetFromEnd: number;
  length: number;
}

interface ContainerItem {
  length?: number;
  padding: number;
  mime?: string;
  semantic?: string;
}

export function readContainerMotionVideoSegment(
  xmp: string,
): ContainerMotionVideoSegment | undefined {
  if (!/Container:Directory/.test(xmp)) return undefined;

  const items = readContainerItems(xmp);
  for (let index = 0; index < items.length; index++) {
    const item = items[index];
    if (!item.length || !isMotionVideoItem(item)) continue;

    const offsetFromEnd = items
      .slice(index)
      .reduce((total, current) => total + (current.length ?? 0) + current.padding, 0);
    if (!Number.isSafeInteger(offsetFromEnd) || offsetFromEnd <= 0) continue;
    return { offsetFromEnd, length: item.length };
  }
  return undefined;
}

function readContainerItems(xmp: string): ContainerItem[] {
  const itemTags = xmp.match(/<[^<>\s]+:Item\b[^<>]*>/g) ?? [];
  return itemTags
    .map((tag) => {
      const attrs = readXmlAttributes(tag);
      const length = readPositiveIntegerAttr(attrs, 'Length');
      const padding = readNonNegativeIntegerAttr(attrs, 'Padding') ?? 0;
      return {
        length,
        padding,
        mime: readAttr(attrs, 'Mime')?.toLowerCase(),
        semantic: readAttr(attrs, 'Semantic')?.toLowerCase(),
      };
    })
    .filter((item) => item.length !== undefined || item.mime || item.semantic);
}

function hasContainerMotionVideoItem(xmp: string): boolean {
  if (!/Container:Directory/.test(xmp)) return false;
  return readContainerItems(xmp).some(isMotionVideoItem);
}

function isMotionVideoItem(item: ContainerItem): boolean {
  return item.mime === 'video/mp4' || item.semantic === 'motionphoto';
}

function readXmlAttributes(tag: string): Map<string, string> {
  const attrs = new Map<string, string>();
  for (const match of tag.matchAll(/([\w:-]+)\s*=\s*(["'])(.*?)\2/g)) {
    attrs.set(match[1].split(':').at(-1) ?? match[1], match[3]);
  }
  return attrs;
}

function readAttr(attrs: Map<string, string>, name: string): string | undefined {
  return attrs.get(name);
}

function readPositiveIntegerAttr(attrs: Map<string, string>, name: string): number | undefined {
  const value = readNonNegativeIntegerAttr(attrs, name);
  return value && value > 0 ? value : undefined;
}

function readNonNegativeIntegerAttr(attrs: Map<string, string>, name: string): number | undefined {
  const raw = readAttr(attrs, name);
  if (raw === undefined) return undefined;
  const value = Number(raw);
  return Number.isSafeInteger(value) && value >= 0 ? value : undefined;
}

export function buildMicroVideoXmp(videoLength: number): Uint8Array {
  const xmp = [
    '<x:xmpmeta xmlns:x="adobe:ns:meta/">',
    '<rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">',
    '<rdf:Description',
    ' xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"',
    ' GCamera:MotionPhoto="1"',
    ' GCamera:MicroVideo="1"',
    ` GCamera:MicroVideoOffset="${videoLength}"`,
    '/>',
    '</rdf:RDF>',
    '</x:xmpmeta>',
  ].join('');
  return textEncoder.encode(`${XMP_HEADER}${xmp}`);
}

export type LivePhotoContainer = 'motion-jpeg';


export async function detectLivePhoto(blob: Blob): Promise<LivePhotoContainer | undefined> {
  if (!isJpeg(blob)) return undefined;
  const packets = await readXmpPackets(blob);
  return packets.some(hasMotionPhotoMarker) ? 'motion-jpeg' : undefined;
}

function isJpeg(blob: Blob): boolean {
  const type = blob.type.split(';', 1)[0].toLowerCase();
  return !type || type === 'image/jpeg' || type === 'image/jpg';
}



interface VideoRange {
  start: number;
  end?: number;
}

export async function extractLivePhotoVideo(blob: Blob): Promise<Blob | undefined> {
  if ((await detectLivePhoto(blob)) !== 'motion-jpeg') return undefined;
  for (const range of await findVideoRangesFromXmp(blob)) {
    const video = await sliceMp4Range(blob, range);
    if (video) return video;
  }

  const start = await findMp4StartFromTail(blob);
  return start === undefined ? undefined : sliceMp4Range(blob, { start });
}

async function findVideoRangesFromXmp(blob: Blob): Promise<VideoRange[]> {
  const ranges: VideoRange[] = [];
  for (const xmp of await readXmpPackets(blob)) {
    const segment = readContainerMotionVideoSegment(xmp);
    if (segment && segment.offsetFromEnd < blob.size) {
      const start = blob.size - segment.offsetFromEnd;
      const end = start + segment.length;
      if (end <= blob.size) ranges.push({ start, end });
    }

    const offset = readMicroVideoOffset(xmp);
    if (offset && offset < blob.size) ranges.push({ start: blob.size - offset });
  }
  return ranges;
}

async function sliceMp4Range(blob: Blob, range: VideoRange): Promise<Blob | undefined> {
  if (range.start < 0 || range.start >= blob.size) return undefined;
  if (range.end !== undefined && (range.end <= range.start || range.end > blob.size)) {
    return undefined;
  }
  const header = await readBytes(blob, range.start, Math.min(blob.size, range.start + 16));
  if (!startsWithFtyp(header)) return undefined;
  return new Blob([blob.slice(range.start, range.end)], { type: 'video/mp4' });
}

export { extractLivePhotoVideo };
