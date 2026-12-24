// Optional Cloudflare Worker CORS Proxy for NeonChat-iOS PWA (v1.1)
// Deploy for free at https://dash.cloudflare.com -> Workers & Pages
// Then put "https://your-worker.your-name.workers.dev/?url=" into NeonChat's CORS Proxy setting.

const ALLOWED_HOSTS = new Set([
  'maas.whu.edu.cn',
  'api.deepseek.com',
  'generativelanguage.googleapis.com',
  'api.openai.com',
  'openrouter.ai',
]);

export default {
  async fetch(request) {
    if (request.method === 'OPTIONS') {
      return new Response(null, {
        status: 204,
        headers: {
          'Access-Control-Allow-Origin': '*',
          'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
          'Access-Control-Allow-Headers': 'Content-Type, Authorization, Accept',
          'Access-Control-Max-Age': '86400',
        },
      });
    }

    const reqUrl = new URL(request.url);
    const target = reqUrl.searchParams.get('url');
    if (!target) {
      return new Response(
        JSON.stringify({
          ok: true,
          service: 'NeonChat-iOS-PWA CORS Proxy',
          usage: 'Append ?url=<encoded-upstream-url>',
          allowedHosts: Array.from(ALLOWED_HOSTS),
        }),
        {
          status: 200,
          headers: {
            'Content-Type': 'application/json; charset=utf-8',
            'Access-Control-Allow-Origin': '*',
          },
        }
      );
    }

    let targetUrl;
    try {
      targetUrl = new URL(target);
    } catch {
      return new Response('Invalid target URL', { status: 400 });
    }

    if (targetUrl.protocol !== 'https:' || !ALLOWED_HOSTS.has(targetUrl.hostname)) {
      return new Response('Host not allowed', { status: 403 });
    }

    const headers = new Headers();
    const auth = request.headers.get('Authorization');
    const ct = request.headers.get('Content-Type');
    const accept = request.headers.get('Accept');
    if (auth) headers.set('Authorization', auth);
    if (ct) headers.set('Content-Type', ct);
    if (accept) headers.set('Accept', accept);

    const upstream = await fetch(targetUrl.toString(), {
      method: request.method,
      headers,
      body: request.method === 'GET' ? undefined : request.body,
    });

    const respHeaders = new Headers(upstream.headers);
    respHeaders.set('Access-Control-Allow-Origin', '*');
    respHeaders.set('Access-Control-Allow-Headers', 'Content-Type, Authorization, Accept');
    // Ensure SSE streaming responses are not buffered
    const respCt = respHeaders.get('Content-Type') || '';
    if (respCt.includes('text/event-stream')) {
      respHeaders.set('Cache-Control', 'no-cache');
      respHeaders.set('X-Accel-Buffering', 'no');
    }

    return new Response(upstream.body, {
      status: upstream.status,
      headers: respHeaders,
    });
  },
};
