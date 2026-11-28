export interface AppRouteResponseLike {
  status: number;
  ok: boolean;
  headers: { get(name: string): string | null };
  arrayBuffer(): Promise<ArrayBuffer>;
  text(): Promise<string>;
}

export interface AppRouteRequestOptions {
  method?: 'GET' | 'POST';
  headers?: Record<string, string>;
  body?: string;
  includeWebViewCookies?: boolean;
  maxBytes?: number;
  timeoutMs?: number;
  signal?: AbortSignal;
}

const BASE64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

function decodeBase64(value: string): Uint8Array {
  const input = value.replace(/\s+/g, '');
  const padding = input.endsWith('==') ? 2 : input.endsWith('=') ? 1 : 0;
  const output = new Uint8Array(Math.max(0, Math.floor(input.length * 3 / 4) - padding));
  let accumulator = 0;
  let bits = 0;
  let offset = 0;
  for (let i = 0; i < input.length; i++) {
    const char = input[i];
    if (char === '=') break;
    const digit = BASE64.indexOf(char);
    if (digit < 0) throw new Error('Invalid native HTTP response encoding');
    accumulator = ((accumulator << 6) | digit) & 0xffff;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      if (offset < output.length) output[offset++] = (accumulator >> bits) & 0xff;
      accumulator &= (1 << bits) - 1;
    }
  }
  if (offset !== output.length) throw new Error('Incomplete native HTTP response encoding');
  return output;
}

/**
 * Returns null outside Android (the app-local userspace WireGuard transport is Android-only) or when the
 * native Android route explicitly reports WireGuard OFF. On Android, bridge loading/capability/readiness,
 * authentication, timeout or transport failures throw; callers must not fall back to direct fetch.
 */
export async function appRoutedHttp(url: string, options: AppRouteRequestOptions): Promise<AppRouteResponseLike | null> {
  if (options.signal?.aborted) throw new Error('Request cancelled');
  // Keep the native module out of pure Node/web test runtimes. On Android, EXPO_OS is inlined by Expo/Metro.
  // Importing the package lazily also avoids eagerly loading its React Native .tsx browser export in Node.
  if (process.env.EXPO_OS !== 'android') return null;
  const { maglevEngine } = await import('maglev-engine');
  const result = await maglevEngine.fetchAppHttp(url, {
    method: options.method ?? 'GET',
    headers: options.headers ?? {},
    body: options.body,
    includeWebViewCookies: options.includeWebViewCookies ?? false,
    maxBytes: options.maxBytes ?? 32 * 1024 * 1024,
    timeoutMs: options.timeoutMs ?? 25000,
  });
  if (!result.ok) throw new Error(result.message || 'The secure app network route failed');
  if (!result.routed) return null;
  if (options.signal?.aborted) throw new Error('Request cancelled');

  const bytes = decodeBase64(result.bodyBase64 ?? '');
  const responseHeaders = new Map<string, string>();
  Object.entries(result.headers ?? {}).forEach(([name, value]) => responseHeaders.set(name.toLowerCase(), value));
  return {
    status: result.status ?? 0,
    ok: (result.status ?? 0) >= 200 && (result.status ?? 0) < 300,
    headers: { get: (name: string) => responseHeaders.get(name.toLowerCase()) ?? null },
    arrayBuffer: async () => {
      const copy = new ArrayBuffer(bytes.length);
      new Uint8Array(copy).set(bytes);
      return copy;
    },
    text: async () => new TextDecoder('utf-8').decode(bytes),
  };
}
