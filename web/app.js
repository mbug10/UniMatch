document.addEventListener('DOMContentLoaded',()=>{
 // The server already chose a layout from the device. Correct the two cases it cannot see:
 // iPads that identify as Macs, and desktop windows dragged narrower than a phone layout needs.
 const page=document.documentElement, deviceName=document.querySelector('#device-name'), layoutName=document.querySelector('#layout-name');
 if(deviceName&&deviceName.textContent==='Mac'&&navigator.maxTouchPoints>1){page.dataset.device='tablet';deviceName.textContent='iPad'}
 const narrow=matchMedia('(max-width:760px)');
 const applyLayout=()=>{page.dataset.layout=page.dataset.device==='phone'||narrow.matches?'phone':'desktop';if(layoutName)layoutName.textContent=page.dataset.layout};
 applyLayout();narrow.addEventListener('change',applyLayout);
 const search=document.querySelector('#team-search'), status=document.querySelector('#search-count');
 if(search){const cards=[...document.querySelectorAll('.match-card')];search.addEventListener('input',()=>{let n=0;for(const card of cards){const show=card.textContent.toLowerCase().includes(search.value.toLowerCase().trim());card.hidden=!show;if(show)n++}status.textContent=search.value? n+' matching teams':'';})}
});
