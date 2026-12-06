/* Vitrola: arruma nomes de músicas.
 * Tira sites, nomes de quem postou ou baixou, número da faixa e enfeites como "(Áudio Oficial)".
 * Também separa "Artista - Música" quando o artista está vazio ou repetido no título. */
window.VitrolaTidy = (() => {
  const TLD = '(?:com|net|org|info|biz|me|io|co|ru|in|cc|tv|fm|to|xyz|top|site|online|club|link|mobi|ws|us|br|pt|eu)';
  const SITE = new RegExp(`(?:https?://)?(?:www\\.)?[a-z0-9][a-z0-9-]*(?:\\.[a-z0-9-]+)*\\.${TLD}(?:\\.[a-z]{2})?(?:/\\S*)?`, 'gi');
  // Sites e programas conhecidos, mesmo escritos sem ".com"
  const NAMES = ['sua ?m[uú]sica', 'palco ?mp3', '4shared', 'mp3 ?juices?', 'baixaki', 'musicas? ?mp3', 'super ?downloads?',
    'free ?mp3', 'mp3 ?skull', 'goear', 'youtube', 'yt ?mp3', 'y2mate', 'savefrom', 'snaptube', 'tubidy', 'mp3 ?download',
    'download ?mp3', 'cifra ?club', 'letras ?mus'];
  const NAMES_RE = new RegExp(`\\b(?:${NAMES.join('|')})\\b`, 'i');
  // Conteúdo de parênteses que é enfeite de quem postou, não parte do nome da música
  const JUNK = /www|\.com|\bmp3\b|download|\bbaix|kbps|\b\d{3}\s*k\b|\bfree\b|gr[aá]tis|ripped|rip\b|youtube|\bletras?\b|lyrics?|v[ií]deo|clipe|oficial|official|[aá]udio|\bhq\b|\bhd\b|exclusiv|lan[cç]amento|vinheta|divulga|promo[cç]|\bdj\b.*\b(?:apresenta|divulga)|postado|enviado|upload|@\w/i;
  // Palavras que podem vir depois de " - " e são parte do nome (não é o artista)
  const PART = /^(?:ao vivo|live|remix|remaster|ac[uú]stic|vers[aã]o|version|edit|instrumental|playback|feat|ft\b|part\b|participa|com |with |mix\b|radio|original|extended|ac[uú]stico|bonus|demo|intro|outro|cover|karaok)/i;
  const UNKNOWN = /^(?:unknown(?: artist)?|<unknown>|desconhecido|artista desconhecido|sem artista|various|v\.?a\.?|n\/a|-+|\?+|artist|artista)$/i;

  const norm = s => s.normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase().replace(/[^a-z0-9]+/g, '');
  const reEsc = s => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

  function base(s, words) {
    s = String(s || '').replace(/_/g, ' ').replace(/\s+/g, ' ');
    for (const w of words) s = s.replace(new RegExp(`[\\[(]?\\s*(?:by|por|de|via|-)?\\s*${reEsc(w)}\\s*[\\])]?`, 'gi'), ' ');
    s = s.replace(/[\[({]([^\])}]*)[\])}]/g, (m, inner) => JUNK.test(inner) || SITE_T.test(inner) || NAMES_RE.test(inner) ? ' ' : m);
    SITE.lastIndex = 0;
    s = s.replace(SITE, ' ');
    s = s.replace(/[\[({]\s*[\])}]/g, ' ');
    return s;
  }
  const SITE_T = new RegExp(SITE.source, 'i');
  const finish = s => s.replace(/\s+/g, ' ').replace(/^[\s\-–—_|.,:;~/\\+*#]+|[\s\-–—_|,:;~/\\+*#]+$/g, '').trim();

  // Partes separadas por " - ", " | ", " – "; as que são só lixo ou só número saem
  function parts(s) {
    return s.split(/\s+[-–—|~]+\s+|\s*\|\s*|\s+[-–—]{2,}\s*/)
      .map(finish)
      .filter(p => p && !/^\d{1,3}$/.test(p) && !NAMES_RE.test(p) && !(JUNK.test(p) && p.split(' ').length <= 4));
  }

  function stripNumber(s) {
    for (let k = 0; k < 2; k++) {
      const before = s;
      s = s.replace(/^\s*(?:(?:faixa|track|trk|cd\s*\d+)\s*)?(?:[a-d]\d{1,2}|\d{1,3})(?:\s*[-.]\s*\d{1,3})?\s*(?:[-–—._)\]:]+\s*)(?=\S)/i, '')   // 01 - , 1. , 02) , 1-03 , A1.
           .replace(/^\s*(?:(?:faixa|track)\s*\d{1,3}|0\d)\s+(?=\D)/i, '');                                                           // 01 Música, Faixa 3 Música
      if (s === before) break;
    }
    return s.replace(/\s*[(\[]\d{1,2}[)\]]\s*$/, '');                                                                                 // "Música (1)" de cópia
  }

  /** Devolve {title, artist, album} arrumados. words: nomes extras para remover. */
  function tidy(t, words = []) {
    words = words.map(w => w.trim()).filter(w => w.length > 1);
    let artist = finish(base(t.artist, words));
    if (UNKNOWN.test(artist) || NAMES_RE.test(artist)) artist = '';
    let album = finish(base(t.album, words));
    if (UNKNOWN.test(album) || NAMES_RE.test(album)) album = '';
    let p = parts(stripNumber(base(t.title, words)));
    p = p.map((x, i) => (i === 0 ? finish(stripNumber(x)) : x)).filter(Boolean);

    if (p.length >= 2) {
      const tail = p.slice(1).join(' - ');
      if (artist && norm(p[0]) === norm(artist)) p = p.slice(1);
      else if (artist && norm(p[p.length - 1]) === norm(artist)) p = p.slice(0, -1);
      else if (!artist && !PART.test(p[1]) && p[0].length <= 60) { artist = p[0]; p = [tail]; }
    }
    p = p.map((x, i) => (i === 0 ? finish(stripNumber(x)) : x)).filter(Boolean);
    let title = finish(p.join(' - '));
    if (!title) title = finish(String(t.title || '')) || 'Sem título';
    return { title: title.slice(0, 200), artist: artist.slice(0, 200), album: album.slice(0, 200) };
  }
  return { tidy };
})();
