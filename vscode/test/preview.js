'use strict';
// Serves the view outside VS Code with a stand-in for the extension host, to look at the layout in a browser:
//   node test/preview.js   ->  http://localhost:8098/
const http = require('http');
const fs = require('fs');
const path = require('path');
const media = path.join(__dirname, '..', 'media');

const THEME = `<style>:root{
--vscode-foreground:#cccccc;--vscode-descriptionForeground:#9d9d9d;--vscode-font-family:"Segoe UI",sans-serif;--vscode-font-size:13px;
--vscode-editor-font-family:Consolas,monospace;--vscode-editor-font-size:13px;--vscode-focusBorder:#0078d4;
--vscode-panel-border:#2b2b2b;--vscode-panel-background:#181818;--vscode-editor-background:#1f1f1f;
--vscode-input-background:#313131;--vscode-input-foreground:#cccccc;--vscode-input-border:#3c3c3c;
--vscode-list-activeSelectionBackground:#04395e;--vscode-list-activeSelectionForeground:#ffffff;--vscode-list-hoverBackground:#2a2d2e;
--vscode-toolbar-hoverBackground:#5a5d5e50;--vscode-charts-green:#89d185;--vscode-charts-red:#f14c4c;
--vscode-button-background:#0078d4;--vscode-button-foreground:#ffffff}body{background:#181818}</style>`;

const SHIM = `<script>
function acquireVsCodeApi(){
  const now=Date.now();
  const row=(i,dir,method,status,url,via,extra)=>Object.assign({id:dir+i,dir,t:now-i*1000,done:true,dur:3+i*17,method,url,status,err:null,size:49+i*31,via},extra||{});
  const data={in:[row(0,'in','POST',201,'http://localhost:8085/orders','127.0.0.1'),row(1,'in','GET',404,'http://localhost:8085/missing','0:0:0:0:0:0:0:1'),
    row(2,'in','GET',200,'http://localhost:8085/call/soap','0:0:0:0:0:0:0:1'),row(3,'in','GET',200,'http://localhost:8085/orders/7?expand=items&page=2','0:0:0:0:0:0:0:1'),
    row(4,'in','GET',0,'http://localhost:8085/slow','0:0:0:0:0:0:0:1',{done:false})],
   out:[row(0,'out','POST',200,'http://www.dneonline.com/calculator.asmx','HttpURLConnection'),row(1,'out','POST',201,'http://localhost:8085/orders','java.net.http'),
    row(2,'out','GET',0,'http://localhost:1/nothing','HttpURLConnection',{err:'java.net.ConnectException: Connection refused'})]};
  const reply=m=>setTimeout(()=>window.postMessage(m,'*'),30);
  let listening=true;
  return {postMessage(m){
    if(m.type==='ready')reply({type:'state',listening,in:data.in,out:data.out});
    if(m.type==='toggleListening'){listening=!listening;reply({type:'listening',listening});}
    if(m.type==='clear'){data[m.dir]=[];reply({type:'rows',dir:m.dir,rows:[]});}
    if(m.type==='select'){const soap=m.dir==='out';reply({type:'detail',detail:{id:m.id,dir:m.dir,method:soap?'POST':'POST',url:(data[m.dir].find(r=>r.id===m.id)||{}).url||'',
      reqHeaders:soap?'SOAPAction: "http://tempuri.org/Add"\\nContent-Type: text/xml; charset=utf-8\\nAccept: text/xml, multipart/related':'Content-Type: application/json\\nUser-Agent: curl/8.19.0\\nAccept: */*',
      reqBody:soap?'<?xml version="1.0" encoding="UTF-8"?>\\n<S:Envelope xmlns:S="http://schemas.xmlsoap.org/soap/envelope/">\\n  <S:Body>\\n    <Add xmlns="http://tempuri.org/">\\n      <intA>5</intA>\\n      <intB>3</intB>\\n    </Add>\\n  </S:Body>\\n</S:Envelope>':'{\\n  "customer": "Ada Lovelace",\\n  "total": 120.5\\n}',
      reqNote:null,response:{line:'HTTP 201  ·  4 ms  ·  68 B',failed:false,headers:'X-Order-Id: 42\\nContent-Type: application/json',body:'{\\n  "customer": "Ada Lovelace",\\n  "total": 120.5,\\n  "id": 42,\\n  "status": "CREATED"\\n}'}}});}
    if(m.type==='send'){reply({type:'sending',dir:m.dir,line:'Sending '+m.method+' '+m.url+' …'});
      setTimeout(()=>window.postMessage({type:'sent',dir:m.dir,response:{line:'HTTP 500  ·  37 ms  ·  21 B',failed:true,headers:'content-type: text/plain',body:'something failed'}},'*'),600);}
  }};
}
</script>`;

http.createServer((request, response) => {
    const name = request.url === '/' ? 'main.html' : path.basename(request.url.split('?')[0]);
    const file = path.join(media, name);
    if (!fs.existsSync(file)) {
        response.writeHead(404).end();
        return;
    }
    if (name === 'main.html') {
        const html = fs.readFileSync(file, 'utf8')
            .replace(/<meta http-equiv="Content-Security-Policy"[^>]*>/, THEME + SHIM)
            .replace('{{style}}', 'main.css').replace('{{script}}', 'main.js').replace(/\{\{nonce\}\}/g, 'preview');
        response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }).end(html);
    } else {
        const type = name.endsWith('.css') ? 'text/css' : name.endsWith('.js') ? 'text/javascript' : 'application/octet-stream';
        response.writeHead(200, { 'Content-Type': type }).end(fs.readFileSync(file));
    }
}).listen(8098, '127.0.0.1', () => console.log('preview on http://localhost:8098/'));
