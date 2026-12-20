// Copy and Download for a key shown once. The key is read from the page; no server endpoint returns it again.
(function () {
  function keyOf(button) {
    var el = document.getElementById(button.getAttribute('data-target'));
    return el ? el.textContent.trim() : '';
  }
  var copy = document.getElementById('copy-key');
  if (copy) {
    copy.addEventListener('click', function () {
      navigator.clipboard.writeText(keyOf(copy)).then(function () {
        copy.textContent = 'Copied';
        setTimeout(function () { copy.textContent = 'Copy'; }, 2000);
      });
    });
  }
  var download = document.getElementById('download-key');
  if (download) {
    download.addEventListener('click', function () {
      var blob = new Blob(['TRIMME_API_KEY=' + keyOf(download) + '\n'], { type: 'text/plain' });
      var link = document.createElement('a');
      link.href = URL.createObjectURL(blob);
      link.download = download.getAttribute('data-file');
      document.body.appendChild(link);
      link.click();
      URL.revokeObjectURL(link.href);
      link.remove();
    });
  }
})();
