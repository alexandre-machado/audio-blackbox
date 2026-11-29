// Build-only capture: never fetch the live site or overwrite live-inventory.json.
import {readFileSync, writeFileSync} from 'node:fs';
import {metadata, sitemap} from '../test/html.mjs';
const base='https://audioblackbox.machado.cc';
const entries=sitemap(readFileSync(new URL('../dist/sitemap.xml',import.meta.url),'utf8'));
const urls=entries.map(({url})=>{
  let path=new URL(url).pathname;
  if(path.endsWith('/')) path+='index.html';
  if(/^\/release\/(privacy-policy|terms)$/.test(path)) path+='.html';
  return {url,...metadata(readFileSync(new URL('../dist'+path,import.meta.url),'utf8'))};
});
writeFileSync(new URL('../test/fixtures/new-host-inventory.json',import.meta.url),JSON.stringify({source:'local build (npm run build)',base,sitemap:entries,urls},null,2)+'\n');
console.log(`Captured ${urls.length} built pages; historical live inventory unchanged.`);
