declare module "bytes" {
  interface BytesOptions {
    unitSeparator?: string;
  }

  function bytes(value: string): number | null;
  function bytes(value: number, options?: BytesOptions): string | null;
  export default bytes;
}

declare module "magnet-uri" {
  export interface MagnetData {
    infoHash?: string;
    name?: string;
    [key: string]: unknown;
  }

  export function decode(uri: string): MagnetData;
  export function encode(data: MagnetData): string;
}
