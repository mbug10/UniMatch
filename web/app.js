document.addEventListener('DOMContentLoaded',()=>{
 // The server already chose a layout from the device. Correct the two cases it cannot see:
 // iPads that identify as Macs, and desktop windows dragged narrower than a phone layout needs.
 const page=document.documentElement, find=s=>document.querySelector(s);
 const narrow=matchMedia('(max-width:760px)');
 const applyLayout=()=>{
  const device=find('#device-name'), layout=find('#layout-name');
  if(device&&device.textContent==='Mac'&&navigator.maxTouchPoints>1){page.dataset.device='tablet';device.textContent='iPad'}
  page.dataset.layout=page.dataset.device==='phone'||narrow.matches?'phone':'desktop';
  if(layout)layout.textContent=page.dataset.layout;
 };
 applyLayout();narrow.addEventListener('change',applyLayout);

 // Team search. Listening on the document keeps it working after a live refresh.
 document.addEventListener('input',e=>{
  if(e.target.id!=='team-search')return;
  const wanted=e.target.value.toLowerCase().trim();let n=0;
  for(const card of document.querySelectorAll('.match-card')){const show=card.textContent.toLowerCase().includes(wanted);card.hidden=!show;if(show)n++}
  find('#search-count').textContent=wanted?n+(n===1?' matching team':' matching teams'):'';
 });

 // Live updates: ask the server every 3 seconds whether anything this person can see has changed.
 if(!find('main[data-live]'))return;
 let edited=false, busy=false;
 document.addEventListener('input',e=>{if(e.target.closest('main'))edited=true});
 const toast=document.createElement('div');toast.className='toast';toast.setAttribute('role','status');toast.hidden=true;document.body.append(toast);
 let hide;
 const say=(text,button)=>{
  toast.textContent=text;clearTimeout(hide);
  if(button){const b=document.createElement('button');b.textContent='Refresh';b.onclick=()=>{toast.hidden=true;refresh()};toast.append(b)}
  else hide=setTimeout(()=>{toast.hidden=true},6000);
  toast.hidden=false;
 };
 const refresh=async()=>{
  const here=new URL(location.href);here.searchParams.delete('msg');
  const answer=await fetch(here);if(!answer.ok)return location.assign('/');
  const fresh=new DOMParser().parseFromString(await answer.text(),'text/html');
  if(!fresh.querySelector('main[data-live]'))return location.reload();
  find('main').replaceWith(fresh.querySelector('main'));find('nav').replaceWith(fresh.querySelector('nav'));
  history.replaceState(null,'',here);edited=false;applyLayout();
 };
 const check=async()=>{
  if(busy||document.hidden)return;busy=true;
  try{
   const answer=await fetch('/live');
   if(answer.status===401)return location.reload();
   if(!answer.ok)return;
   const [state,note,...text]=(await answer.text()).split('\n'), main=find('main');
   if(state===main.dataset.live)return;
   const message=Number(note)>Number(main.dataset.note)?text.join(' '):'';
   // Never replace a page someone is typing in: offer a button instead.
   if(edited||main.contains(document.activeElement)&&document.activeElement.matches('input,select')){main.dataset.live=state;main.dataset.note=note;say(message||'Something changed.',true)}
   else{await refresh();if(message)say(message)}
  }catch{/* offline for a moment: try again next time */}finally{busy=false}
 };
 setInterval(check,3000);document.addEventListener('visibilitychange',check);
});
