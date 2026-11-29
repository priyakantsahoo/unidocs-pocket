// Small-format illustrations for the type selector, document rows and details.
function formatIcon(type) {
  const sheet = (base, fold, detail) =>
    '<path fill="'+base+'" d="M9 2h16l7 7v27H9a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2Z"/>'+
    '<path fill="'+fold+'" d="M25 2v6a1 1 0 0 0 1 1h6Z"/>'+detail;
  const letters = (value,x,y,size) =>
    '<text x="'+x+'" y="'+y+'" font-family="Arial,sans-serif" font-size="'+size+'" font-weight="bold" fill="white" text-anchor="middle">'+value+'</text>';
  const plaque = (color,letter) => '<rect x="2" y="12" width="17" height="18" rx="2" fill="'+color+'"/>'+letters(letter,10.5,25,12);
  const icons = {
    All:'<path fill="#e9a211" d="M2 8a2 2 0 0 1 2-2h10l3 4h15a2 2 0 0 1 2 2v17H2Z"/><path fill="#ffce35" d="M7 14h29l-5 17H2Z"/>',
    PDF:sheet('#d52e36','#9e1c25','<path d="M15 18c4-6 5-11 3-11-3 0 0 8 5 10 5 1 4-3 0-2-5 0-13 3-12 6 1 2 4-1 6-5" fill="none" stroke="#fff" stroke-width="1.4" stroke-linecap="round"/>'
       +letters('PDF',19.5,31,8)),
    Word:sheet('#297ad1','#1753a3','<path fill="#3a91dd" d="M7 9h25v7H7Z"/><path fill="#256fc0" d="M7 16h25v7H7Z"/><path fill="#1553a5" d="M7 23h25v11H7Z"/><path d="M22 15h6m-6 4h6m-6 4h6" stroke="white" opacity=".7" stroke-width="1.2"/>')+plaque('#1755a5','W'),
    Excel:sheet('#198652','#096137','<path fill="#2ca36b" d="M7 9h25v8H7Z"/><path fill="#147346" d="M7 24h25v11H7Z"/><path d="M21 12v17m5-17v17m-7-13h11m-11 5h11m-11 5h11" stroke="white" opacity=".55" stroke-width="1"/>')+plaque('#0f683d','X'),
    PowerPoint:'<path fill="#f58448" d="M19 4a15 15 0 0 1 15 15H19Z"/><path fill="#e6602c" d="M17 6v15h16A15 15 0 1 1 17 6Z"/><path fill="#ce4e25" d="M4 22h29a15 15 0 0 1-29 0Z"/>'+plaque('#bf451f','P'),
    Text:sheet('#647982','#435b64','<path d="M12 13h15m-15 4h15m-15 4h12" stroke="white" stroke-width="1.4"/>'+letters('TXT',19.5,31,7)),
    Markdown:sheet('#6868aa','#48457d',letters('M↓',19.5,24,12)),
    HTML:sheet('#16848e','#12616a',letters('&lt;/&gt;',19.5,24,11))
  };
  return '<svg class="format-svg" viewBox="0 0 38 38" aria-hidden="true">'+icons[type]+'</svg>';
}
