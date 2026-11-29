(function () {
  if (!window.Plyr) return;

  function aplicar(video) {
    if (video.dataset.plyr === '1' || video.closest('.plyr')) return;
    video.dataset.plyr = '1';
    video.setAttribute('playsinline', '');

    var player = new Plyr(video, {
      controls: ['play-large', 'play', 'progress', 'current-time',
                 'mute', 'volume', 'settings', 'fullscreen'],
      settings: ['speed'],
      speed: { selected: 1, options: [0.5, 0.75, 1, 1.25, 1.5, 2] },
      fullscreen: { enabled: true, fallback: true, iosNative: false },
      seekTime: 10,
      i18n: {
        play: 'Reproduzir', pause: 'Pausar', mute: 'Mudo', unmute: 'Som',
        enterFullscreen: 'Tela cheia', exitFullscreen: 'Sair da tela cheia',
        settings: 'Configurações', speed: 'Velocidade', normal: 'Normal'
      }
    });

    player.on('ready', function () {
      var box = player.elements.container;
      var ultimo = 0;
      box.addEventListener('touchend', function (e) {
        var agora = Date.now();
        if (agora - ultimo < 300) {
          var r = box.getBoundingClientRect();
          var x = e.changedTouches[0].clientX - r.left;
          if (x < r.width / 3) player.rewind(10);
          else if (x > r.width * 2 / 3) player.forward(10);
        }
        ultimo = agora;
      });
    });
  }

  document.querySelectorAll('video').forEach(aplicar);

  if (!window.__plyrObserver && document.body) {
    window.__plyrObserver = new MutationObserver(function () {
      document.querySelectorAll('video:not([data-plyr="1"])').forEach(aplicar);
    });
    window.__plyrObserver.observe(document.body, { childList: true, subtree: true });
  }
})();
