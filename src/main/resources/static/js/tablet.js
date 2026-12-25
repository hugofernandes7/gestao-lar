(function () {
    'use strict';

    // Ficha: volta sozinha à grelha após 60 s sem interação.
    var destino = document.body.getAttribute('data-voltar');
    if (destino) {
        var temporizador;
        var reiniciar = function () {
            clearTimeout(temporizador);
            temporizador = setTimeout(function () { window.location.href = destino + '?auto=1'; }, 60000);
        };
        ['pointerdown', 'touchstart', 'click', 'keydown', 'input'].forEach(function (nome) {
            document.addEventListener(nome, reiniciar, { passive: true });
        });
        document.body.addEventListener('htmx:afterRequest', reiniciar);
        reiniciar();
    }

    // Painel de nota: põe o cursor (no fim do texto) na caixa, para o teclado do tablet aparecer.
    function focarCaixaDeTexto() {
        var caixa = document.querySelector('[data-foco]');
        if (!caixa) return;
        caixa.focus();
        var fim = caixa.value.length;
        try { caixa.setSelectionRange(fim, fim); } catch (e) { /* ignorar */ }
    }
    document.body.addEventListener('htmx:afterSettle', focarCaixaDeTexto);
    focarCaixaDeTexto();

    // Se um pedido falhar, avisa em vez de ficar calado.
    function mostrarErro(e) {
        var caixa = document.getElementById('erro-ligacao');
        if (!caixa) {
            caixa = document.createElement('div');
            caixa.id = 'erro-ligacao';
            caixa.setAttribute('role', 'alert');
            document.body.appendChild(caixa);
        }
        // 404: o utente foi desativado, ou o registo não é dele. Tentar outra vez não resolve.
        var desapareceu = e.detail && e.detail.xhr && e.detail.xhr.status === 404;
        caixa.textContent = desapareceu ? 'Nada ficou guardado: este utente já não está disponível. Volte à grelha.'
            : 'Não foi possível guardar. Tente outra vez.';
        caixa.style.display = 'block';
        setTimeout(function () { caixa.style.display = 'none'; }, 6000);
    }
    document.body.addEventListener('htmx:responseError', mostrarErro);
    document.body.addEventListener('htmx:sendError', mostrarErro);
})();
