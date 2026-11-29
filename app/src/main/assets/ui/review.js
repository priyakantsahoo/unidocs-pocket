"use strict";

function smartInbox(){
  const pending=docs().filter(d=>!d.reviewed&&d.available);
  const groups=new Map();
  for(const d of pending){
    const key=d.directory||d.source;
    if(!groups.has(key))groups.set(key,[]);
    groups.get(key).push(d);
  }
  let html=back()+title('Smart Inbox',countLabel(pending.length,'document')+' to review')+
    button('exclusions','Ignored folders','','link');
  if(!pending.length)return html+'<p class="empty">You’re caught up. Newly discovered documents will appear here.</p>';
  for(const group of groups.values()){
    const first=group[0],source=first.directoryLabel||first.source;
    html+='<section><div class="section-head inbox-group"><h2>'+esc(source)+'</h2>'+
      (first.directory?button('ignoreAsk','Ignore folder',first.id,'link'):'')+'</div>'+
      group.map(d=>documentRow(d,'')).join('')+'</section>';
  }
  return html;
}
function exclusions(){
  modal('Ignored folders',(model.excluded||[]).length?model.excluded.map(f=>
    '<div class="folder-line"><span class="file-info">'+esc(f.label)+'</span>'+button('restoreDirectory','Restore',f.key,'link')+'</div>').join(''):
    '<p class="fine">Choose Ignore folder in Smart Inbox or a document’s menu to exclude a source folder.</p>');
}
function markReviewed(ids){
  Pocket.reviewDocuments(JSON.stringify(ids));
  close();reloadModel();
  if(route.page==='Selection')actions.back();else render();
  toast(countLabel(ids.length,'document')+' marked reviewed');
}

let duplicateRequest=0,duplicateReport=null,duplicateBusy=false;
function scanDuplicates(){
  duplicateReport=null;duplicateBusy=true;
  if(route.page!=='Duplicates')go('Duplicates');else render();
  Pocket.scanDuplicates(++duplicateRequest);
}
function duplicateView(){
  let html=back()+title('Duplicate review',duplicateBusy?'Checking file contents…':'Identical files in your library');
  if(duplicateBusy)return html;
  html+=button('duplicates','Scan again','','link');
  if(!duplicateReport||duplicateReport.error)return html+'<p class="empty">The scan could not finish. Try again.</p>';
  let groups=0;
  duplicateReport.groups.forEach((group,i)=>{
    const files=group.ids.map(doc).filter(d=>d&&d.available);
    if(files.length<2)return;
    groups++;
    html+='<section class="duplicate-set"><div class="section-head"><h2>'+files.length+' copies'+'</h2>'+
      button('chooseCopy','Review copies',i,'link')+'</div>'+files.map(copyLine).join('')+'</section>';
  });
  if(!groups)html+='<p class="empty">No identical copies found among the files checked.</p>';
  if(duplicateReport.skipped)html+='<p class="fine">'+countLabel(duplicateReport.skipped,'file')+' could not be checked.</p>';
  return html;
}
function copyLine(d){
  return '<div class="copy-line">'+badge(d)+'<span class="file-info"><strong>'+esc(d.name)+'</strong><span class="sub">'+
    esc(d.deleteLocation||d.source)+' · '+esc(d.size)+'</span></span></div>';
}
function chooseCopy(index){
  const group=duplicateReport.groups[index];
  const files=group.ids.map(doc).filter(d=>d&&d.available);
  if(files.length<2){scanDuplicates();return;}
  modal('Choose the copy to keep','<form id="keep-copy">'+files.map(d=>'<label class="check"><input type="radio" required name="keep" value="'+d.id+'">'+copyLine(d)+'</label>').join('')+
    '<button class="btn full">Review removal</button></form>');
  document.querySelector('#keep-copy').onsubmit=event=>{
    event.preventDefault();
    const keep=Number(event.currentTarget.elements.keep.value);
    const kept=files.find(d=>d.id===keep),others=files.filter(d=>d.id!==keep);
    if(!kept)return;
    modal('Remove duplicate copies?','<h3>Keep</h3>'+copyLine(kept)+'<h3>Permanently delete</h3>'+others.map(copyLine).join('')+
      '<div class="decision">'+button('close','Cancel','','btn alt')+'<button class="btn danger" id="remove-copies">Delete '+(others.length===1?'1 copy':others.length+' copies')+'</button></div>');
    document.querySelector('#remove-copies').onclick=()=>{
      deleting=true;
      sheetBody.innerHTML='<h2 id="sheet-title">Verifying and removing copies…</h2>';
      const selected=others.map(d=>({id:d.id,name:d.name,stamp:d.stamp,bytes:d.bytes}));
      Pocket.cleanDuplicates(duplicateRequest,keep,group.digest,JSON.stringify(selected));
    };
  };
}
window.duplicatesFound=(request,report)=>{
  if(request!==duplicateRequest)return;
  duplicateBusy=false;duplicateReport=report;
  if(route.page==='Duplicates')render();
};
window.duplicatesCleaned=(request,report)=>{
  deleting=false;close();reloadModel();
  if(route.page==='Duplicates')scanDuplicates();
  if(report.error)toast(report.error);
  else if(report.failures.length)modal('Cleanup result','<p>'+report.deleted+' removed</p>'+report.failures.map(f=>
    '<div class="copy-line"><span><strong>'+esc(f.name)+'</strong><span class="sub">'+esc(f.reason)+'</span></span></div>').join('')+button('close','Done','','btn full'));
  else toast(report.deleted===1?'1 copy removed':report.deleted+' copies removed');
  if(welcomeAfterDelete){welcomeAfterDelete=false;window.showPocketWelcome();}
};
Object.assign(actions,{
  smartInbox:()=>go('Smart Inbox'),duplicates:scanDuplicates,chooseCopy,exclusions,
  reviewOne:id=>markReviewed([Number(id)]),reviewSelected:()=>markReviewed([...route.chosen]),
  ignoreAsk:id=>{
    const d=doc(id);if(!d||!d.directory)return;
    modal('Ignore this folder?','<p class="fine">'+esc(d.directoryLabel)+' and its subfolders will be hidden from Pocket. Your files stay on the device. Restore the folder from Ignored folders.</p><div class="decision">'+button('close','Cancel','','btn alt')+button('ignoreDirectory','Ignore folder',id)+'</div>');
  },
  ignoreDirectory:id=>{Pocket.ignoreDirectory(Number(id));close();reloadModel();render();toast('Folder ignored');},
  restoreDirectory:key=>{Pocket.restoreDirectory(key);reloadModel();render();exclusions();toast('Folder restored. Scanning for documents…');}
});
