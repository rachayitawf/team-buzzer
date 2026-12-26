// Makes stand-alone programs that run without Node: npm run build
const fs = require('fs');
const { execFileSync } = require('child_process');
const TARGETS = { 'windows-x64': 'Team Buzzer.exe', 'darwin-arm64': 'Team Buzzer', 'darwin-x64': 'Team Buzzer', 'linux-x64': 'team-buzzer' };
fs.mkdirSync('build', { recursive: true });
fs.writeFileSync('build/page.js', 'globalThis.BUZZER_PAGE = ' + JSON.stringify(fs.readFileSync('public/index.html', 'utf8')) + ';\n');
fs.writeFileSync('build/entry.js', "require('./page.js');\nrequire('../server.js');\n");
for (const [t, name] of Object.entries(TARGETS)) {
  if (process.argv[2] && process.argv[2] !== t) continue;
  fs.mkdirSync('dist/' + t, { recursive: true });
  execFileSync('npx', ['bun', 'build', '--compile', '--target=bun-' + t, 'build/entry.js', '--outfile', `dist/${t}/${name}`], { stdio: 'inherit' });
}
