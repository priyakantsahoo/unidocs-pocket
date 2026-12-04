"use strict";

const paths = {
  camera:'<path d="M3 8h4l1.5-3h7L17 8h4v12H3z"/><circle cx="12" cy="13" r="3.5"/>',
  inbox:'<path fill="#d4ecec" d="m3 14 2.8-5.2h12.4L21 14v4a1.6 1.6 0 0 1-1.6 1.6H4.6A1.6 1.6 0 0 1 3 18z"/><path fill="#fff" d="M7 13.7V4.9c0-.8.6-1.4 1.4-1.4H15l2 2v8.2"/><path d="M10 7h4m-4 3h4"/><path fill="#b8dcdd" d="M3 14h5l1.5 2h5l1.5-2h5v4a1.6 1.6 0 0 1-1.6 1.6H4.6A1.6 1.6 0 0 1 3 18z"/>',
  favorites:'<path d="m12 3 2.8 5.7 6.2.9-4.5 4.4 1.1 6.2-5.6-3-5.6 3 1.1-6.2L3 9.6l6.2-.9Z"/>',
  sort:'<path d="M4 5h15M4 10h11M4 15h7m7-5v10m-3-3 3 3 3-3"/>',
  open:'<path d="M14 3h7v7m0-7L10 14m0-9H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-5"/>',
  library: '<path d="M4 5v14m5-14v14m5-14v14m3-13 3 13"/>',
  folders: '<path d="M3 6a1 1 0 0 1 1-1h6l2 3h8a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1z"/>',
  search: '<circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 4.5 4.5"/>',
  sources: '<rect x="6" y="2.5" width="12" height="19" rx="3"/><path d="M10 5h4m-3 13h2"/>',
  plus: '<path d="M12 5v14M5 12h14"/>', back:'<path d="m11 5-7 7 7 7M4 12h16"/>',
  arrow:'<path d="m10 6 6 6-6 6"/>', next:'<path d="M4 12h16m-6-6 6 6-6 6"/>',
  more:'<circle cx="12" cy="5" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="12" cy="19" r="1"/>',
  close:'<path d="m6 6 12 12M6 18 18 6"/>',
  pdf:'<path d="M5 2h9l5 5v15H5zM14 2v6h5M8 17c5-7 2-10 2-7s2 7 6 6-5-3-8 2"/>',
  word:'<path d="M5 2h9l5 5v15H5zM14 2v6h5M8 12h8m-8 3h8m-8 3h5"/>',
  sheet:'<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 9h18m-18 5h18M9 9v11"/>',
  slides:'<path d="M3 4h18M5 4v12h14V4M12 16v4m-5 1 5-2 5 2M8 12l3-3 2 1 3-3"/>',
  text:'<path d="M4 5h16M4 10h15M4 15h11M4 20h8"/>', code:'<path d="m8 7-5 5 5 5m8-10 5 5-5 5m-3-14-2 18"/>',
  share:'<circle cx="6" cy="12" r="3"/><circle cx="18" cy="5" r="3"/><circle cx="18" cy="19" r="3"/><path d="m9 10 6-4M9 14l6 4"/>',
  save:'<path d="M12 3v13m-5-5 5 5 5-5M4 17v4h16v-4"/>'
};
const icon = name => '<svg aria-hidden="true" viewBox="0 0 24 24">'+paths[name]+'</svg>';
const esc = value => String(value).replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const formats = {
  PDF:['PDF','#f1ddd1','#913a23','pdf'], Word:['Word','#dce5ed','#315a7d','word'],
  Excel:['Excel','#e1e8d7','#426335','sheet'], PowerPoint:['PPT','#f0e5cd','#815b22','slides'],
  Markdown:['Markdown','#e7e0ef','#644d77','text'], HTML:['HTML','#d9e7e5','#366662','code']
};
let model={docs:[],folders:[],labels:[],sources:[]}, settingsDirty=true;
let pageData={docs:[],total:0,offset:0};
const pageSize=32;
const dateFormatter=new Intl.DateTimeFormat(undefined,{day:'2-digit',month:'short',year:'numeric'});
let searchTimer, searchToken=0;
function requestForRoute(){
  const filter=route.page==='Selection'?route.filter:route;
  return JSON.stringify({page:filter.page,value:filter.value,type:filter.type,query:filter.query,offset:route.offset||0});
}
function acceptPage(data){
  pageData=data;route.offset=data.offset;model.docs=data.docs;
}
function pager(){
  if(pageData.total<=pageSize)return '';
  const position=pageData.offset;
  return '<div class="page-nav">'+(position?button('pageStep','Previous',-1,'btn alt'):'')+
    '<span>'+(position+1)+'–'+Math.min(position+pageSize,pageData.total)+' of '+pageData.total+'</span>'+
    (position+pageSize<pageData.total?button('pageStep','Next',1,'btn alt'):'')+'</div>';
}
function readDocs(ids){return JSON.parse(Pocket.records(JSON.stringify(ids)));}
function ensureSettings(){if(settingsDirty){Object.assign(model,JSON.parse(Pocket.settings()));settingsDirty=false;}}

const screen=document.querySelector('#screen'), nav=document.querySelector('nav'), sheet=document.querySelector('#sheet'), sheetBody=document.querySelector('#sheet-body');
let route={page:'Welcome'}, trail=[], timer;
const docs=()=>model.docs;
const doc=id=>model.docs.find(d=>d.id===Number(id))||readDocs([Number(id)])[0];
const countLabel=(n,singular)=>n+' '+singular+(n===1?'':'s');
const tone=t=>'style="--tone:'+formats[t][1]+';--fg:'+formats[t][2]+'"';
const act=(action,value='')=>'data-action="'+action+'" data-value="'+esc(value)+'"';
const iconButton=(action,name,label,value='',cls='round')=>'<button class="'+cls+'" '+act(action,value)+' title="'+esc(label)+'" aria-label="'+esc(label)+'">'+icon(name)+'</button>';
const button=(action,label,value='',cls='btn')=>'<button class="'+cls+'" '+act(action,value)+'>'+esc(label)+'</button>';
const option=(action,name,label,desc,value='')=>'<button class="option" '+act(action,value)+'>'+icon(name)+'<span><strong>'+esc(label)+'</strong><span class="sub">'+esc(desc)+'</span></span></button>';
const title=(label,sub='',extra='')=>'<div class="heading"><div><h1>'+esc(label)+'</h1>'+(sub?'<p class="subtitle">'+esc(sub)+'</p>':'')+'</div>'+extra+'</div>';
const subhead=(label,action='',value='',link='')=>'<div class="section-head"><h2>'+esc(label)+'</h2>'+(action?button(action,link,value,'link'):'')+'</div>';
const back=()=>iconButton('back','back','Go back','','back');
const badge=d=>'<span class="file-icon" '+tone(d.type)+'>'+formatIcon(d.type)+'</span>';
function starButton(d,cls){
  const label='Favorite '+d.name;
  return '<button class="star '+cls+'" '+act('favorite',d.id)+' aria-label="'+esc(label)+'" aria-pressed="'+Boolean(d.favorite)+'" title="'+(d.favorite?'Remove from favorites':'Add to favorites')+'">'+icon('favorites')+'</button>';
}
function documentActions(id){
  return '<div class="document-actions" role="group" aria-label="Document actions">'+
    iconButton('open','open','Open',id,'doc-action primary')+
    iconButton('file','folders','Organize',id,'doc-action')+
    iconButton('share','share','Share',id,'doc-action')+starButton(doc(id),'doc-action')+'</div>';
}
function recognitionAction(d){
  if(!d.available||d.ocrPages>=0)return '';
  const retry=d.coverage.includes('retry OCR');
  if(d.canRecognize)return button('recognizePdf',retry?'Retry text recognition':'Recognize text',d.id,'link');
  return retry?button('retryOcr','Retry text recognition',d.id,'link'):'';
}
function fileDate(timestamp){
  const day=new Date(timestamp);
  if(!(timestamp>0)||!Number.isFinite(day.getTime()))return '';
  return dateFormatter.format(day);
}
const sortFields={
  activity:{label:'New, then last opened',initial:'desc'},
  name:{label:'Name',asc:'A to Z',desc:'Z to A',initial:'asc'},
  date:{label:'Document date',asc:'Oldest first',desc:'Newest first',initial:'desc'},
  size:{label:'Size',asc:'Smallest first',desc:'Largest first',initial:'desc'},
  type:{label:'Type',asc:'A to Z',desc:'Z to A',initial:'asc'}
};
function sortPreference(){
  const [key,direction]=(model.sort||'activity-desc').split('-');
  if(!Object.prototype.hasOwnProperty.call(sortFields,key)||!['asc','desc'].includes(direction))return {key:'activity',direction:'desc'};
  return {key,direction};
}
function sortControl(){
  const {key,direction}=sortPreference();
  return '<button class="sort-control" '+act('sort')+' aria-label="Sort by '+sortFields[key].label+(key==='activity'?'':', '+sortFields[key][direction])+'">'+
    icon('sort')+sortFields[key].label+(key==='activity'?'':' <span aria-hidden="true">'+(direction==='asc'?'↑':'↓')+'</span>')+'</button>';
}
function sortSheet(){
  const {key,direction}=sortPreference();
  modal('Sort documents','<form id="sort-form"><fieldset class="sort-fields"><legend>Sort by</legend>'+
    Object.entries(sortFields).map(([field,info])=>'<label class="check"><input type="radio" name="field" value="'+field+'" '+(field===key?'checked':'')+'>'+info.label+'</label>').join('')+
    '</fieldset><label>Order<select id="sort-direction" class="field"></select></label><button class="btn full">Apply sort</button></form>');
  const form=document.querySelector('#sort-form'),order=document.querySelector('#sort-direction');
  function directions(field,selected){
    order.parentElement.hidden=field==='activity';
    if(field==='activity'){order.innerHTML='';return;}
    const settings=sortFields[field];
    order.innerHTML=['asc','desc'].map(value=>'<option value="'+value+'">'+settings[value]+'</option>').join('');
    order.value=selected;
  }
  directions(key,direction);
  form.onchange=e=>{if(e.target.name==='field')directions(e.target.value,sortFields[e.target.value].initial);};
  form.onsubmit=e=>{
    e.preventDefault();
    model.sort=form.elements.field.value+'-'+(order.value||'desc');
    Pocket.saveSort(model.sort);route.offset=0;close();render();screen.scrollTop=0;
  };
}
function rows(items,query='',limit=items.length){
  if(!items.length)return '<p class="empty">'+(query?'No matching documents. Try another word or file type.':'No documents here yet.')+'</p>';
  const sorted=items;
  let content;
  if(sortPreference().key==='activity'){
    const boundary=sorted.findIndex(d=>d.lastOpened>0);
    const newFiles=boundary<0?sorted:sorted.slice(0,boundary);
    const opened=boundary<0?[]:sorted.slice(boundary);
    const newCount=Math.min(newFiles.length,Math.max(Math.ceil(limit/2),limit-opened.length));
    const section=(label,files,dateField)=>files.length?'<section><h3 class="activity-heading">'+label+'</h3>'+files.map(d=>documentRow(d,query,d[dateField])).join('')+'</section>':'';
    content=section('New documents',newFiles.slice(0,newCount),'creationDate')+section('Last opened',opened.slice(0,limit-newCount),'documentDate');
  }else{
    content=sorted.slice(0,limit).map(d=>documentRow(d,query)).join('');
  }
  return '<div class="list-tools">'+sortControl()+'</div>'+content;
}
function documentRow(d,query,timestamp=d.documentDate){
  const inText=query && d.snippet;
  const metadata=[fileDate(timestamp),d.size,d.label,d.available?'':'Unavailable'].filter(Boolean).join(' · ');
  return '<div class="row" data-document="'+d.id+'"><button class="row-main" '+act('detail',d.id)+'>'+badge(d)+'<span class="file-info"><span class="name">'+esc(d.name)+'</span><span class="sub">'+esc(metadata)+'</span>'+(inText?'<span class="matched">'+esc(d.snippet)+'</span>':'')+'</span></button>'+starButton(d,'round')+iconButton('menu','more','Actions for '+d.name,d.id,'more')+'</div>';
}

function tiles(){
  return '<div class="types" aria-label="Browse by file type">'+['All',...Object.keys(formats)].map(t=>
    '<button class="type" '+(t==='All'?act('all'):act('type',t))+'><span>'+formatIcon(t)+'</span><strong>'+esc(t==='All'?'All':formats[t][0])+'</strong></button>'
  ).join('')+'</div>';
}
function welcome(){
  return '<div class="welcome"><div class="welcome-copy"><div class="app-wordmark"><b class="pocket-mark" aria-hidden="true"></b>Unidocs Pocket</div><h1>Your documents,<br>in one place.</h1><p>Find, file and share your documents<br>right from your phone.</p></div><div class="welcome-art" role="img" aria-label="A reader holding a tablet surrounded by colorful document tiles"></div>'+button('start','Get started  →','','btn full')+'</div>';
}
function home(){
  return '<button class="searchbox" '+act('goSearch')+'>'+icon('search')+'Search your documents…</button>'+tiles()+
    subhead('All Documents','all','','See all')+(docs().length?rows(docs(),'',6):'<div class="empty"><h2>Add your first documents</h2><p>Scan this phone, connect a folder, or import selected documents into Pocket.</p>'+button('add','Add documents')+'</div>');
}
function folders(){
  const counts=JSON.parse(Pocket.counts());
  return '<p class="eyebrow">Your collections</p>'+title('Folders','Group documents across device locations.',iconButton('newFolder','plus','Create a folder','','add'))+
    '<button class="unfiled-row" '+act('unfiled')+'>'+icon('folders')+'<span>Unfiled documents</span><strong>'+counts.unfiled+'</strong>'+icon('arrow')+'</button><div class="stack">'+model.folders.map(f=>'<button class="folder-line" '+act('folder',f)+'><span class="folder-icon">'+icon('folders')+'</span><span class="file-info"><strong>'+esc(f)+'</strong><span class="sub">'+countLabel((counts.folders[f]||0),'document')+'</span></span>'+icon('arrow')+'</button>').join('')+'</div>'+subhead('Categories')+'<div class="chips">'+model.labels.map(label=>button('category',label+' · '+(counts.labels[label]||0),label,'chip')).join('')+'</div>';
}
function searchResults(quiet=false){
  clearTimeout(searchTimer);
  const token=++searchToken;
  const box=document.querySelector('#results');
  const q=(route.query||'').trim();
  if(!q&&(!route.type||route.type==='All')){
    model.docs=[];box.innerHTML='<p class="fine">Enter a word or choose a file type.</p>';return;
  }
  if(!quiet)box.innerHTML='<p class="fine" role="status">Searching…</p>';
  searchTimer=setTimeout(()=>Pocket.searchPage(requestForRoute(),token),120);
}
window.searchComplete=(token,data)=>{
  if(route.page!=='Search'||token!==searchToken)return;
  const box=document.querySelector('#results');
  if(data.error){box.textContent=data.error;return;}
  const stamp=JSON.stringify([requestForRoute(),data,model.sort]);
  if(box.dataset.stamp===stamp&&box.querySelector('.section-head'))return;
  acceptPage(data);box.dataset.stamp=stamp;
  box.innerHTML=subhead(countLabel(data.total,'result'))+rows(data.docs,route.query)+pager();
};
let lastPaint="";
function render(onlyChanges=false){
  const p=route.page;
  clearTimeout(searchTimer);searchToken++;
  if(p!=='Welcome'){
    ensureSettings();
    if(p==='Detail')model.docs=readDocs([route.id]);
    else if(!['Folders','Search','Types'].includes(p))acceptPage(JSON.parse(Pocket.page(requestForRoute(),false)));
  }
  if(!['Welcome','Folders','Detail','Search','Types'].includes(p)){
    const stamp=JSON.stringify([requestForRoute(),route.page,model.sort,pageData]);
    if(onlyChanges&&stamp===lastPaint)return;
    lastPaint=stamp;
  }else lastPaint='';
  document.querySelector('#phone').classList.toggle('first-run',p==='Welcome');
  const hour=new Date().getHours();
  const greeting=hour<12?'Good morning':hour<18?'Good afternoon':'Good evening';
  document.querySelector('.identity').innerHTML=p==='Library'?'<span class="greeting">'+greeting+'</span><strong>Reader <span aria-hidden="true">👋</span></strong>':'<span class="app-wordmark"><b class="pocket-mark" aria-hidden="true"></b>Unidocs Pocket</span>';
  const inbox=document.querySelector('#header-inbox');
  inbox.hidden=p!=='Library';
  if(p==='Library'){
    const pending=pageData.pending;
    inbox.setAttribute('aria-label','Smart Inbox · '+pending);
    inbox.innerHTML=icon('inbox')+(pending?'<span class="inbox-count" aria-hidden="true">'+(pending>99?'99+':pending)+'</span>':'');
  }
  document.querySelector('#header-add').hidden=p!=='Library';
  document.querySelector('#sources').hidden=p==='Selection';
  const top=trail[0]?.page||p;
  nav.innerHTML=['Library','Favorites','Folders','Search'].map(n=>'<button '+act('tab',n)+(top===n?' aria-current="page"':'')+'><span>'+icon(n.toLowerCase())+'</span>'+n+'</button>').join('');
  if(p==='Welcome')screen.innerHTML=welcome();
  else if(p==='Library')screen.innerHTML=home();
  else if(p==='Smart Inbox')screen.innerHTML=smartInbox()+pager();
  else if(p==='Favorites'){
    const favorites=docs().filter(d=>d.favorite);
    screen.innerHTML=title('Favorites',countLabel(pageData.total,'document'))+
      (favorites.length?rows(favorites)+pager():'<p class="empty">Tap the star beside a document to keep it here.</p>');
  } else if(p==='Folders')screen.innerHTML=folders();
  else if(p==='Search'){
    screen.innerHTML='<p class="eyebrow">Local index</p>'+title('Search','Find words in filenames, labels and document text.')+'<label class="searchbox">'+icon('search')+'<input type="search" id="query" aria-label="Search documents" placeholder="Search words inside documents" value="'+esc(route.query||'')+'"></label><div class="chips">'+['All',...Object.keys(formats)].map(t=>button('filter',t,t,'chip '+((route.type||'All')===t?'on':''))).join('')+'</div><div id="results"></div>';
    document.querySelector('#query').oninput=e=>{route.query=e.target.value;route.offset=0;searchResults();};searchResults();
  } else if(p==='Detail'){
    const d=doc(route.id);
    if(!d){tab('Library');return;}
    const date=fileDate(d.documentDate),created=fileDate(d.creationDate);
    screen.innerHTML=back()+'<div class="detail-icon">'+badge(d)+'</div><p class="eyebrow">Document details</p><h1 class="detail-title">'+esc(d.name)+'</h1>'+documentActions(d.id)+linkedCopies(d)+'<dl class="facts">'+[...(created&&d.dateKind!=='Created'?[['Created',created]]:[]),...(date?[[d.dateKind,date]]:[]),['Location',d.source],['Size',d.size],['Folders',d.folders.join(', ')||'Unfiled'],['Classification',d.label?(d.group!==d.label?d.group+' · ':'')+d.label:'Unclassified'],...(d.label&&d.classificationReason?[['Why this label',d.classificationReason]]:[]),['Search coverage',d.ocrPages>=0?(d.ocrPages?'OCR · '+countLabel(d.ocrPages,'page')+' processed':'OCR queued'):d.coverage],['Access',d.available?'Available':'Reconnect source']].map(([k,v])=>'<div><dt>'+k+'</dt><dd>'+esc(v)+'</dd></div>').join('')+'</dl>'+recognitionAction(d)+button('label','Change label',d.id,'link')+button('export','Save a copy to…',d.id,'link');
  } else if(p==='Selection'){renderSelection();
  } else if(p==='Types')screen.innerHTML=back()+title('File types','Automatically grouped by format.')+'<div class="stack">'+tiles(true)+'</div>';
  else {
    const list=docs(),label=['Folder','Label','Type'].includes(p)?route.value:p;
    screen.innerHTML=back()+title(label,countLabel(pageData.total,'document'),p==='Folder'?iconButton('manage','more','Manage folder',label):'')+
      (p==='Unfiled'?'<p class="fine">Use a document’s action menu to file it in a folder.</p>':'')+rows(list)+pager();
  }
}
function go(page,props={}){trail.push(route);route={page,...props};render();screen.scrollTop=0;screen.focus();}
function tab(page){trail=[];route={page};render();screen.scrollTop=0;screen.focus();}
function toast(msg){const n=document.querySelector('#notice');n.textContent=msg;n.className='show';clearTimeout(timer);timer=setTimeout(()=>n.className='',3000);}
function modal(title,html){sheetBody.innerHTML='<div class="sheet-head"><h2 id="sheet-title">'+esc(title)+'</h2>'+iconButton('close','close','Close')+'</div>'+html;if(!sheet.open)sheet.showModal();sheet.scrollTop=0;}
function close(){if(deleting)return;if(sheet.open)sheet.close();}
function organize(id){const d=readDocs([Number(id)])[0];if(!d)return;modal('Organize document','<p class="fine">'+esc(d.name)+' can belong to several folders.</p><div class="stack">'+model.folders.map(f=>'<label class="check"><input name="membership" type="checkbox" value="'+esc(f)+'" '+(d.folders.includes(f)?'checked':'')+'>'+esc(f)+'</label>').join('')+'</div>'+button('newDuring','Create a folder',id,'link')+button('saveMembership','Save folders',id,'btn full'));}
function nameForm(current='',id=''){modal(current?'Rename folder':'Create a folder','<form id="folder-form"><label>Folder name<input class="field" id="folder-name" maxlength="60" required value="'+esc(current)+'" autofocus></label><p class="fine" id="error" role="alert"></p><button class="btn full">Save folder</button></form>');document.querySelector('#folder-form').onsubmit=e=>{
  e.preventDefault();const input=document.querySelector('#folder-name'),f=input.value.trim();
  if(!f||model.folders.some(v=>v!==current&&v.toLowerCase()===f.toLowerCase())){document.querySelector('#error').textContent='Enter a unique folder name.';return;}
  const error=Pocket.folder(current?'rename':'create',current,f);
  if(error){document.querySelector('#error').textContent=error;return;}
  if(current)route.value=f;
  reloadModel();render();if(id){organize(id);for(const box of sheet.querySelectorAll('[name=membership]'))box.checked=pendingFolders.includes(box.value)||box.value===f;}else close();toast('Folder saved');
};}
let pendingFolders=[];
function deviceOption(){
  if(!model.deviceSupported||model.deviceActive)return '';
  return option('deviceInfo','search','Scan my device','Find supported documents across shared storage, including Downloads');
}
function deviceInfo(){
  modal('Scan my device','<p class="fine">Pocket can find PDFs, Office files, Markdown and HTML in shared storage, including Downloads and accessible media folders.</p><p class="callout">Android calls this permission “All files access”. It grants read and write access to shared storage. Pocket’s scanner only reads files and keeps its search index on this phone.</p><p class="fine">You can stop scanning and remove its index in Device sources.</p>'+button('enableDevice',model.deviceGranted?'Start scanning':'Continue to Settings','','btn full'));
}
function sources(){
  ensureSettings();
  modal('Device sources','<p class="fine">Pocket database · '+esc(model.databaseSize||'')+'</p><p class="fine">Pocket checks connected sources automatically in the background and when you return. Android may delay background checks to save battery.</p><div class="stack">'+model.sources.map(s=>'<div class="option">'+icon('folders')+'<span><strong>'+esc(s.name)+'</strong><span class="sub">'+esc(s.status)+'</span></span></div>').join('')+option('exclusions','folders','Ignored folders','Manage folder exclusions')+deviceOption()+(model.deviceActive?option('stopAsk','close','Stop device scanning','Remove device-scan entries and their search index'):'')+(model.deviceGranted?button('systemAccess','Android permission settings','','link'):'')+option('tree','folders','Connect a folder','Choose a folder on this phone')+option('refresh','library','Refresh library','Scan connected folders for new or changed files')+'</div>');
}
function updateDocument(id){
  const updated=readDocs([Number(id)])[0];
  const index=model.docs.findIndex(d=>d.id===Number(id));
  if(!updated||index<0||!['All documents','Type','Favorites','Library'].includes(route.page)){render();return;}
  const previous=model.docs[index];
  model.docs[index]=updated;
  const row=screen.querySelector('[data-document="'+updated.id+'"]');
  if(row)row.outerHTML=documentRow(updated,'',sortPreference().key==='activity'&&!updated.lastOpened?updated.creationDate:updated.documentDate);
  if(route.page==='Library'&&previous.reviewed!==updated.reviewed)render();
}
window.sourceStatus=()=>{if(sheet.open&&document.querySelector("#sheet-title")?.textContent==="Device sources"){settingsDirty=true;sources();}};
function reloadModel(){settingsDirty=true;}
window.refreshPocket=()=>{
  if(route.page==='Welcome'){settingsDirty=true;return;}
  reloadModel();
  if(route.page==='Search'){ensureSettings();searchResults(true);return;}
  render(true);
  if(sheet.open && document.querySelector('#sheet-title').textContent==='Device sources')sources();
};
window.pocketBack=()=>{
  if(deleting)return true;
  if(sheet.open){close();return true;}
  if(trail.length){actions.back();return true;}
  if(!['Welcome','Library'].includes(route.page)){tab('Library');return true;}
  return false;
};
const actions={
  start:()=>tab('Library'),welcome:()=>{close();tab('Welcome');},
  close,tab,back:()=>{route=trail.pop()||{page:'Library'};render();screen.scrollTop=0;screen.focus();},goSearch:()=>{tab('Search');document.querySelector('#query').focus();},
  types:()=>go('Types'),type:t=>go('Type',{value:t}),all:()=>go('All documents'),unfiled:()=>go('Unfiled'),folder:f=>go('Folder',{value:f}),
  favorite:id=>{
    const d=doc(id);
    if(!d)return;
    const saved=Pocket.setFavorite(d.id,!d.favorite);
    const starred=!d.favorite;
    close();
    if(saved){
      d.favorite=starred;
      if(route.page==='Favorites')render();
      else for(const star of document.querySelectorAll('[data-action="favorite"][data-value="'+d.id+'"]')){
        star.setAttribute('aria-pressed',String(starred));
        star.title=starred?'Remove from favorites':'Add to favorites';
      }
    }else render();
    toast(saved?(starred?'Added to favorites':'Removed from favorites'):'Document is no longer in the library');
  },
  detail:id=>{close();go('Detail',{id});}, filter:t=>{route.offset=0;route.type=t;render();},file:organize,newFolder:()=>nameForm(),
  newDuring:id=>{pendingFolders=[...sheet.querySelectorAll('[name=membership]:checked')].map(n=>n.value);nameForm('',id);},
  saveMembership:id=>{Pocket.file(Number(id),JSON.stringify([...sheet.querySelectorAll('[name=membership]:checked')].map(n=>n.value)));close();updateDocument(id);toast('Folders updated');},
  manage:f=>modal(f,'<div class="stack">'+button('rename','Rename folder',f,'btn alt')+button('removeAsk','Remove folder',f,'btn alt')+'</div>'),
  rename:f=>nameForm(f),removeAsk:f=>modal('Remove '+f+'?','<p class="fine">Documents stay in your library. Those without another folder will appear in Unfiled.</p>'+button('removeFolder','Remove folder',f,'btn full')),
  removeFolder:f=>{Pocket.folder('remove',f,'');reloadModel();close();tab('Folders');toast('Folder removed');},
  category:value=>go('Label',{value}),
  label:id=>modal('Document classification','<p class="fine">Your choice is kept when the file is indexed again.</p><div class="stack">'+[...model.labels,'Unclassified'].map(label=>button('setLabel',label,Number(id)+'|'+label,'btn alt')).join('')+'</div>'),
  setLabel:selection=>{const [id,label]=selection.split('|');Pocket.label(Number(id),label==='Unclassified'?'':label);close();updateDocument(id);},
  menu:id=>{const file=readDocs([Number(id)])[0];if(!file)return;modal(file.name,documentActions(id)+'<div class="stack">'+(copyGroup(id)?option('chooseCopy','folders','Manage identical copies','Choose a copy to keep',id):'')+option('detail','library','Document details','Location, folders and classification',id)+option('selectOne','folders','Select documents','Move or delete several files',id)+(!file.reviewed?button('reviewOne','Mark reviewed',id,'btn alt'):'')+(file.directory?button('ignoreAsk','Ignore this folder',id,'btn alt'):'')+option('export','save','Save a copy to…','Choose a device location',id)+'</div>');},
  open:id=>{close();Pocket.document('open',Number(id));},share:id=>{close();Pocket.document('share',Number(id));},
  export:id=>{close();Pocket.document('export',Number(id));},
  add:()=>modal('Add documents','<div class="stack">'+option('smartScan','camera','Smart Scan','Capture pages and save a searchable scan in Pocket')+option('pick','word','Import files','Keep selected documents in the Pocket inbox')+option('tree','folders','Connect a folder','Index files in their original location')+deviceOption()+'</div>'),
  deviceInfo,enableDevice:()=>{close();Pocket.deviceScan('enable');},
  stopAsk:()=>modal('Stop device scanning?','<p class="fine">Pocket will remove entries found only by the device scan, including their text index and folder assignments. Your files, connected folders and inbox copies stay on the phone.</p>'+button('stopDevice','Stop and remove index','','btn full')),
  stopDevice:()=>{close();Pocket.deviceScan('stop');},systemAccess:()=>{close();Pocket.deviceScan('settings');},
  smartScan:()=>{close();Pocket.smartScan();},
  recognizePdf:id=>{const queued=Pocket.recognizePdf(Number(id));reloadModel();render();toast(queued?'Text recognition queued':'Check document access and try again.');},
  retryOcr:id=>{Pocket.retryOcr(Number(id));toast('Recognizing text…');},
  sources,tree:()=>{close();Pocket.picker(true);},pick:()=>{close();Pocket.picker(false);},refresh:()=>{close();Pocket.refreshSources();toast('Scanning connected folders…');}
};
let deleting=false;
let welcomeAfterDelete=false;
window.showPocketWelcome=()=>{
  if(deleting){welcomeAfterDelete=true;return;}
  close();tab('Welcome');
};
function startSelection(first){
  close();
  const filter={...route,page:route.page==='Library'?'All documents':route.page};
  go('Selection',{filter,offset:route.offset||0,reviewing:route.page==='Smart Inbox',chosen:new Set(first?[Number(first)]:[]),sourceFolder:route.page==='Folder'?route.value:''});
  if(first&&!docs().some(d=>d.id===Number(first))){
    const ids=JSON.parse(Pocket.page(requestForRoute(),true)).ids;
    const index=ids.indexOf(Number(first));
    if(index>=0){route.offset=Math.floor(index/pageSize)*pageSize;render();}
  }
  const selected=screen.querySelector('input[data-select-id]:checked');
  if(selected)selected.closest('label').scrollIntoView({block:'nearest'});
}
function renderSelection(){
  const list=docs();
  const count=route.chosen.size;
  screen.innerHTML=back()+title('Select documents',count+' selected')+
    '<div class="list-tools">'+button('selectAll',count===pageData.total?'Clear selection':'Select all','','link')+'</div>'+
    list.map(d=>'<label class="row selectable"><input type="checkbox" data-select-id="'+d.id+'" '+(route.chosen.has(d.id)?'checked':'')+'>'+badge(d)+'<span class="file-info"><span class="name">'+esc(d.name)+'</span><span class="sub">'+esc(d.source)+'</span></span></label>').join('')+pager();
  nav.innerHTML='<div class="bulk-bar"><button class="btn alt" '+act('moveSelected')+(count?'':' disabled')+'>Move to folder</button><button class="btn '+(route.reviewing?'alt':'danger')+'" '+act(route.reviewing?'reviewSelected':'deleteSelected')+(count?'':' disabled')+'>'+(route.reviewing?'Mark reviewed':'Delete')+'</button></div>';
  document.querySelector('#sources').hidden=true;
}
function selectedDocs(){
  const ids=[...route.chosen],files=[];
  for(let i=0;i<ids.length;i+=128)files.push(...readDocs(ids.slice(i,i+128)));
  return files;
}
function chooseDestination(){
  const source=route.sourceFolder;
  const destinations=model.folders.filter(f=>f!==source);
  modal('Move to folder','<p class="fine">'+countLabel(route.chosen.size,'document')+
    (source?' will move out of '+esc(source)+'. Other folder memberships stay in place.':' will use the destination as their only Pocket folder.')+
    '</p><form id="move-form"><label>Destination<select class="field" id="dest">'+destinations.map((f,i)=>'<option value="'+i+'">'+esc(f)+'</option>').join('')+
    '<option value="new">Create a new folder…</option></select></label><label id="new-dest">Folder name<input class="field" maxlength="60" id="dest-name"></label><p class="fine" role="alert" id="move-error"></p><button class="btn full">Move here</button></form>');
  const select=document.querySelector('#dest'),name=document.querySelector('#dest-name');
  select.onchange=()=>{name.required=select.value==='new';document.querySelector('#new-dest').hidden=!name.required;};select.onchange();
  document.querySelector('#move-form').onsubmit=e=>{
    e.preventDefault();
    const create=select.value==='new',destination=create?name.value.trim():destinations[Number(select.value)];
    const count=route.chosen.size;
    deleting=true;
    for(const control of e.target.elements)control.disabled=true;
    document.querySelector('#move-error').textContent='Moving documents…';
    window.moveFinished=error=>{
      deleting=false;
      if(error){
        for(const control of document.querySelector('#move-form').elements)control.disabled=false;
        document.querySelector('#move-error').textContent=error;
      }else{close();reloadModel();actions.back();toast(countLabel(count,'document')+' moved to '+destination);}
      if(welcomeAfterDelete){welcomeAfterDelete=false;window.showPocketWelcome();}
    };
    Pocket.move(JSON.stringify([...route.chosen]),source,destination,create);
  };
}
function confirmDeletion(){
  const files=selectedDocs();
  if(!files.length)return;
  let offset=0;
  modal('Delete '+countLabel(files.length,'file')+'?', '<p class="fine">This permanently deletes the listed files and removes them from all Pocket folders.</p><ul class="delete-list"></ul><div class="page-nav" id="delete-pages"></div><div class="decision">'+button('close','Cancel','','btn alt')+'<button id="confirm-delete" class="btn danger">Delete permanently</button></div>');
  function showFiles(){
    sheet.querySelector('.delete-list').innerHTML=files.slice(offset,offset+pageSize).map(d=>'<li><strong>'+esc(d.name)+'</strong><span class="sub">'+(d.inbox?'Pocket inbox copy':'Original · '+esc(d.deleteLocation||d.source))+'</span></li>').join('');
    const controls=sheet.querySelector('#delete-pages');
    controls.replaceChildren();
    if(files.length<=pageSize)return;
    for(const [label,step] of [['Previous',-1],['Next',1]]){
      const b=document.createElement('button');b.className='btn alt';b.textContent=label;
      b.disabled=step<0?offset===0:offset+pageSize>=files.length;
      b.onclick=()=>{offset+=step*pageSize;showFiles();};controls.append(b);
    }
  }
  showFiles();
  const snapshot=files.map(d=>({id:d.id,stamp:d.stamp,bytes:d.bytes}));
  document.querySelector('#confirm-delete').onclick=()=>{
    deleting=true;sheetBody.innerHTML='<h2 id="sheet-title">Deleting files…</h2>';
    Pocket.deleteFiles(JSON.stringify(snapshot));
  };
}
window.bulkDeleted=report=>{
  deleting=false;close();reloadModel();
  if(route.page==='Selection'){
    if(report.failures.length){route.chosen=new Set(report.failures.map(f=>f.id));render();}
    else actions.back();
  }
  if(report.failures.length)modal('Deletion result','<p>'+report.deleted+' deleted · '+report.failures.length+' could not be deleted.</p><ul class="delete-list">'+
    report.failures.map(f=>'<li><strong>'+esc(f.name)+'</strong><span class="sub">'+esc(f.reason)+'</span></li>').join('')+'</ul>'+button('close','Done','','btn full'));
  else toast(countLabel(report.deleted,'file')+' deleted');
  if(welcomeAfterDelete){welcomeAfterDelete=false;window.showPocketWelcome();}
};
Object.assign(actions,{
  sort:sortSheet,selectOne:startSelection,
  pageStep:step=>{route.offset=Math.max(0,(route.offset||0)+Number(step)*pageSize);render();screen.scrollTop=0;},
  selectAll:()=>{
    const ids=JSON.parse(Pocket.page(requestForRoute(),true)).ids;
    route.chosen=ids.every(id=>route.chosen.has(id))?new Set():new Set(ids);
    renderSelection();
  },
  moveSelected:chooseDestination,deleteSelected:confirmDeletion
});
// Delegate to the list so search, category and folder results share the same gesture.
let press=null, consumeRelease=false;
function cancelPress(){
  if(press)clearTimeout(press.timer);
  press=null;
}
document.addEventListener('pointerdown',event=>{
  consumeRelease=false;
  cancelPress();
  const row=event.target.closest('.row-main[data-action="detail"]');
  if(!row||!event.isPrimary||event.button!==0)return;
  press={pointer:event.pointerId,x:event.clientX,y:event.clientY,timer:setTimeout(()=>{
    cancelPress();
    if(!row.isConnected)return;
    consumeRelease=true;
    startSelection(row.dataset.value);
  },480)};
},true);
document.addEventListener('pointermove',event=>{
  if(press&&event.pointerId===press.pointer&&Math.hypot(event.clientX-press.x,event.clientY-press.y)>10)cancelPress();
},true);
for(const event of ['pointerup','pointercancel'])document.addEventListener(event,cancelPress,true);
screen.addEventListener('scroll',cancelPress,{passive:true});
window.addEventListener('blur',cancelPress);
document.addEventListener('visibilitychange',cancelPress);
screen.addEventListener('contextmenu',event=>{if(event.target.closest('.row-main')||consumeRelease)event.preventDefault();});
document.addEventListener('click',event=>{
  if(consumeRelease&&event.detail!==0){
    consumeRelease=false;event.preventDefault();event.stopImmediatePropagation();
  }
},true);
screen.addEventListener('change',e=>{
  if(!e.target.matches('[data-select-id]'))return;
  const id=Number(e.target.dataset.selectId);
  if(e.target.checked)route.chosen.add(id);else route.chosen.delete(id);
  screen.querySelector('.subtitle').textContent=route.chosen.size+' selected';
  screen.querySelector('[data-action=selectAll]').textContent=route.chosen.size===pageData.total?'Clear selection':'Select all';
  for(const b of nav.querySelectorAll('button'))b.disabled=!route.chosen.size;
});
sheet.addEventListener('cancel',e=>{if(deleting)e.preventDefault();});
document.querySelector('#header-add').innerHTML=icon('plus');
document.querySelector('#header-add').onclick=actions.add;
document.querySelector('#sources').innerHTML=icon('sources');
document.querySelector('#sources').onclick=sources;
document.addEventListener('click',e=>{const target=e.target.closest('[data-action]');if(target)actions[target.dataset.action]?.(target.dataset.value);});
sheet.addEventListener('click',e=>{if(!deleting&&e.target===sheet){const b=sheet.getBoundingClientRect();if(e.clientY<b.top||e.clientX<b.left||e.clientX>b.right||e.clientY>b.bottom)close();}});
render();
