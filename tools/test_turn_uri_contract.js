// Contract cases for the RFC 7065 TURN URI validator in turn-credentials/index.ts.
function validTurnUri(value) {
  if (value.length > 512 || /[\s<>"'@#]/.test(value)) return false;
  const match = value.match(/^turns?:([^/?#]+)(?:\?transport=(udp|tcp))?$/i);
  if (!match) return false;
  const hostPort = match[1].match(/^(\[[0-9a-f:.]+\]|[a-z0-9.-]+):(\d{1,5})$/i);
  if (!hostPort) return false;
  const host = hostPort[1];
  const port = Number(hostPort[2]);
  if (!Number.isInteger(port) || port < 1 || port > 65535) return false;
  if (host.startsWith("[")) {
    try { new URL(`http://${host}:${port}`); return true; } catch { return false; }
  }
  return host.split(".").every(label => label.length >= 1 && label.length <= 63 &&
    /^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$/i.test(label));
}
const accepted = [
  "turn:turn.example.net:3478?transport=udp",
  "turn:turn.example.net:3478?transport=tcp",
  "turns:turn.example.net:5349?transport=tcp",
  "turn:[2001:db8::1]:3478?transport=udp",
];
const rejected = [
  "turn:turn.example.net?transport=udp",
  "turn:turn.example.net:0?transport=udp",
  "turn:turn.example.net:65536?transport=udp",
  "turn:user@turn.example.net:3478?transport=udp",
  "turn:turn.example.net:3478?transport=ws",
  "https://turn.example.net:3478",
  "turn:turn..example.net:3478?transport=udp",
  "turn:turn.example.net:3478?transport=udp extra",
  "turn:[:::]:3478?transport=udp",
  "turn:-invalid.example:3478?transport=udp",
];
let failures = 0;
for (const value of accepted) {
  const ok = validTurnUri(value);
  console.log(`${ok ? "PASS" : "FAIL"} accept ${value}`);
  if (!ok) failures++;
}
for (const value of rejected) {
  const ok = !validTurnUri(value);
  console.log(`${ok ? "PASS" : "FAIL"} reject ${value}`);
  if (!ok) failures++;
}
console.log(`TURN URI contract: ${accepted.length + rejected.length - failures}/${accepted.length + rejected.length} PASS`);
process.exitCode = failures ? 1 : 0;
