import assert from 'node:assert/strict';
import {initAdminModeration} from '../../src/main/resources/static/js/modules/admin-moderation.js';
let click;
const status = {}, input = {}, button = {};
const root = {dataset:{}, querySelector:s=>({'[data-mod-status]':status,'[data-mod-new-kw]':input}[s]),
  addEventListener:(type,fn)=>{if(type==='click') click=fn}};
globalThis.document={documentElement:{getAttribute:()=>null},getElementById:()=>null,querySelector:s=>s==='[data-admin-moderation]'?root:null};
globalThis.window={addEventListener(){}};
globalThis.MutationObserver=class {observe(){}};
let response;
globalThis.fetch=async (_,opts)=>opts.method?response():Response.json({});
initAdminModeration();
await new Promise(resolve=>setImmediate(resolve));
const submit=()=>click({target:{closest:s=>s==='[data-mod-add-kw]'?button:null}});
for (const result of [()=>new Response(null,{status:400}),()=>({ok:true,redirected:true,json:async()=>({ok:true})}),()=>{throw Error()},()=>Response.json({ok:false})]) {
  input.value='QA_VERIFY_word';
  status.textContent='';
  response=result;
  await submit();
  assert.equal(input.value,'QA_VERIFY_word');
  assert.ok(status.textContent);
}
response=()=>Response.json({ok:true});
await submit();
assert.equal(input.value,'');
input.value='QA_VERIFY_first';
const pending=submit();
input.value='QA_VERIFY_next';
await pending;
assert.equal(input.value,'QA_VERIFY_next');
console.log('6 checks passed');
