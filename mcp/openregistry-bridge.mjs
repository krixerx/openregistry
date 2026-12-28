// Starts mcp-remote for Claude Desktop with a local stack (docs/mcp.md, "Connecting Claude"). It
// sets process.argv itself, because a Windows shell would strip the quotes of the JSON argument.
// OPENREGISTRY_MCP_URL points it elsewhere. mcp-remote comes from the global npm folder.

import { execSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const MCP_URL = process.env.OPENREGISTRY_MCP_URL ?? 'http://localhost:3000/mcp';
const npmRoot = execSync('npm root -g', { encoding: 'utf8', shell: true }).trim();
const proxyPath = join(npmRoot, 'mcp-remote', 'dist', 'proxy.js');
if (!existsSync(proxyPath)) {
  console.error(`mcp-remote not found at ${proxyPath}. Run: npm install -g mcp-remote`);
  process.exit(1);
}
const PROXY_ENTRY = pathToFileURL(proxyPath).href;

const clientInfo = JSON.stringify({
  client_id: 'openregistry-mcp',
  token_endpoint_auth_method: 'none',
});

process.argv = [process.argv[0], PROXY_ENTRY, MCP_URL, '--static-oauth-client-info', clientInfo];

await import(PROXY_ENTRY);
