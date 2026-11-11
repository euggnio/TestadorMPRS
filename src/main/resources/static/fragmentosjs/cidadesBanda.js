var eventSource = new EventSource("/stream");
var linha = {
    'nome': '@END',
    'velocidade': '',
};

eventSource.onmessage = function (event) {
    const jsonData = event.data.replace(/^data:\s*/, "");
    const obj = JSON.parse(jsonData);

    const statusAtual = document.getElementById("statusAtual");
    const statusTeste = document.getElementById("statusTeste");
    const rodando = document.getElementById("rodando");
    const live = document.getElementById("live");

    if (obj.nome === "@END" || obj.nome === "Desligando") {
        if (linha.nome !== "@END") {
            document.getElementById(linha.nome)
                ?.classList.remove("text-shadows");

            getDataAtualizada(linha.nome);
        }

        linha.nome = "@END";
        linha.velocidade = "";

        if (statusAtual) statusAtual.textContent = "PARADO";
        if (statusTeste) statusTeste.textContent = "Iniciar teste";
        rodando?.classList.remove("loader");
        live?.classList.remove("on");

        return;
    }

    if (linha.nome !== obj.nome) {
        if (linha.nome !== "@END") {
            document.getElementById(linha.nome)
                ?.classList.remove("text-shadows");

            getDataAtualizada(linha.nome);
        }

        linha = obj;
    }

    document.getElementById(linha.nome)
        ?.classList.add("text-shadows");

    if (statusAtual) statusAtual.textContent = "EM EXECUÇÃO";
    if (statusTeste) statusTeste.textContent = "Parar teste";
    rodando?.classList.add("loader");
    live?.classList.add("on");

    trocarDadosAtuais();
};

function getDataAtualizada(id) {
    fetch(`/data?idCidade=${id}`, { method: "GET" })
        .then(response => response.text())
        .then(data => {
            const jsonData = data.replace("data:", "");
            const obj = JSON.parse(jsonData);

            const tr = document.getElementById(id);
            if (!tr) return;

            const band = tr.querySelector(".js-band");
            if (band) {
                band.dataset.banda = obj.ultimoTesteBanda || "";
                if (typeof renderBanda === "function") renderBanda(tr);
            }

            const dataEl = tr.querySelector(".js-data");
            if (dataEl) dataEl.textContent = obj.dataUltimoTeste || "";

            const pill = tr.querySelector(".js-res");
            if (pill) {
                pill.textContent = obj.check ? "OK" : "NÃO OK";
                pill.classList.toggle("ok", !!obj.check);
                pill.classList.toggle("bad", !obj.check);
            }

            tr.dataset.r = obj.check ? "ok" : "bad";

            if (typeof filterTable === "function") filterTable();
        })
        .catch(error => console.error("Erro ao atualizar dados:", error));
}

function trocarDadosAtuais() {
    const cidadeAtual = document.getElementById("cidadeAtual");
    const velocidadeAtual = document.getElementById("velocidadeAtual");

    if (cidadeAtual) cidadeAtual.textContent = linha.nome;

    if (velocidadeAtual) {
        const tr = document.getElementById(linha.nome);
        const vel = tr?.querySelector(".js-vel")?.textContent?.trim();
        velocidadeAtual.textContent = vel ? vel : "";
    }
}

function selectCity(){
    const params = new URLSearchParams(window.location.search);
    if(params.size == 0) return

    const cidadeFiltrar = params.get('cidade');
    const pesquisa = document.getElementById("search")
    if (!pesquisa || !cidadeFiltrar) return

    pesquisa.value = cidadeFiltrar
    filterTable()
}
window.addEventListener('load', selectCity);

var pacoteTimer = null;
function gerarPacote() {
    var area = document.getElementById("redePacotes");
    var live = document.getElementById("live");
    if (!area || !live || !live.classList.contains("on")) return;
    var p = document.createElement("div");
    p.className = "pacote";
    p.style.top = (8 + Math.random() * 84) + "%";
    p.style.animationDuration = (1.6 + Math.random() * 1.6) + "s";
    area.appendChild(p);
    p.addEventListener("animationend", function () { p.remove(); });
}
function iniciarPacotes() {
    if (pacoteTimer) return;
    pacoteTimer = setInterval(gerarPacote, 90);
}
function pararPacotes() {
    clearInterval(pacoteTimer);
    pacoteTimer = null;
    var area = document.getElementById("redePacotes");
    if (area) area.innerHTML = "";
}
document.addEventListener("DOMContentLoaded", function () {
    var live = document.getElementById("live");
    if (!live) return;
    if (live.classList.contains("on")) iniciarPacotes();
    new MutationObserver(function (mutations) {
        mutations.forEach(function (m) {
            if (m.attributeName !== "class") return;
            if (live.classList.contains("on")) iniciarPacotes();
            else pararPacotes();
        });
    }).observe(live, { attributes: true, attributeFilter: ["class"] });
});
