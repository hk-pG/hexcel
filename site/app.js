const images = [...document.querySelectorAll('.screen img')];
const dots = [...document.querySelectorAll('.dots button')];
let current = 0;

function show(index) {
  current = (index + images.length) % images.length;
  images.forEach((image, i) => {
    image.hidden = i !== current;
    dots[i].setAttribute('aria-current', String(i === current));
  });
}

dots.forEach((dot, i) => dot.onclick = () => show(i));
document.querySelector('#prev').onclick = () => show(current - 1);
document.querySelector('#next').onclick = () => show(current + 1);

const dialog = document.querySelector('dialog');
const video = dialog.querySelector('video');
const preview = dialog.querySelector('img');
const caption = dialog.querySelector('strong');

function openMedia(demo) {
  video.hidden = !demo;
  preview.hidden = demo;
  caption.textContent = demo ? '操作デモ' : images[current].alt;
  dialog.showModal();
  if (demo) {
    video.currentTime = 0;
    video.play().catch(() => { /* Browser controls remain available. */ });
  } else {
    preview.src = images[current].src;
    preview.parentElement.scrollTo(0, 0);
  }
}

document.querySelectorAll('[data-demo]').forEach(button => button.onclick = () => openMedia(true));
document.querySelectorAll('.screen, #zoom').forEach(button => button.onclick = () => openMedia(false));
dialog.querySelector('button').onclick = () => dialog.close();
dialog.onclick = event => {
  if (event.target === dialog) dialog.close();
};
dialog.onclose = () => video.pause();

// Keep the links to GitHub's latest release until both packages are available.
async function loadRelease() {
  const response = await fetch('https://api.github.com/repos/hk-pG/hexcel/releases/latest', {
    referrerPolicy: 'no-referrer'
  });
  if (!response.ok) return;
  const { tag_name: tag, assets } = await response.json();
  if (!/^v\d+\.\d+\.\d+$/.test(tag)) return;

  const base = 'Hexcel-' + tag.slice(1);
  const jar = base + '.jar';
  const zip = base + '-windows-x64.zip';
  const ready = name => assets.some(asset => asset.name === name && asset.state === 'uploaded');
  if (!ready(jar) || !ready(zip)) return;

  const releases = 'https://github.com/hk-pG/hexcel/releases';
  const notes = document.querySelector('#download .wrap > a');
  notes.href = document.querySelector('.release').href = releases + '/tag/' + tag;
  notes.querySelector('span').textContent = tag + ' のリリースノート';
  document.querySelector('.release b').textContent = tag;
  document.querySelector('#windows').href = releases + '/download/' + tag + '/' + zip;
  document.querySelector('#jar').href = releases + '/download/' + tag + '/' + jar;
  document.querySelector('#download code').textContent = 'java -jar ' + jar;
}

loadRelease().catch(() => console.warn('最新版の情報を取得できないため、GitHub Releases に案内します。'));
