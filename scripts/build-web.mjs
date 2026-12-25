import { mkdir, copyFile } from 'node:fs/promises';

const files = ['index.html', 'styles.css', 'app.js'];
await mkdir('dist', { recursive: true });
await Promise.all(files.map(file => copyFile(file, `dist/${file}`)));
console.log(`Prepared ${files.length} Live-TG-Proxy web assets in dist/`);
