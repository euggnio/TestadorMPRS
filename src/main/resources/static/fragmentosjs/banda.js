/* ============================================================
   banda.js — Teste de Banda
   Barras RX/TX, tira de histórico e filtro (busca + segmento).
   Carrega depois de javascript.js e sobrescreve filterTable.
   ============================================================ */

function parseBanda(textoBanda) {
    const rxMatch = textoBanda && textoBanda.match(/RX:\s*([\d.,]+)/i);
    const txMatch = textoBanda && textoBanda.match(/TX:\s*([\d.,]+)/i);
    if (!rxMatch || !txMatch) return null;
    const rx = parseFloat(rxMatch[1].replace(",", "."));
    const tx = parseFloat(txMatch[1].replace(",", "."));
    if (isNaN(rx) || isNaN(tx)) return null;
    return { rx, tx };
}

function parseLimite(textoLimite) {
    const m = textoLimite && textoLimite.match(/([\d.,]+)/);
    if (!m) return null;
    const limite = parseFloat(m[1].replace(",", "."));
    if (isNaN(limite) || limite <= 0) return null;
    return limite;
}

function pintarBarra(fill, valor, limite) {
    const pct = Math.min((valor / limite) * 100, 100);
    fill.style.width = pct.toFixed(1) + "%";
    fill.classList.toggle("bad", pct < 80);
    fill.title = pct.toFixed(0) + "% do contratado";
}

function renderBanda(tr) {
    if (!tr) return;
    const band = tr.querySelector(".js-band");
    if (!band) return;

    const dados = parseBanda(band.dataset.banda);
    const limite = parseLimite(band.dataset.limite);

    if (!dados || !limite) {
        band.hidden = true;
        return;
    }

    band.hidden = false;
    band.innerHTML = "";

    [["RX", dados.rx], ["TX", dados.tx]].forEach(function (par) {
        const rotulo = par[0];
        const valor = par[1];

        const row = document.createElement("div");
        row.className = "bar-row";

        const chave = document.createElement("span");
        chave.textContent = rotulo;

        const barra = document.createElement("span");
        barra.className = "bar";
        const fill = document.createElement("span");
        fill.className = "bar-fill";
        barra.appendChild(fill);

        const val = document.createElement("span");
        val.className = "bar-val";
        val.textContent = valor.toFixed(1).replace(".", ",");

        row.appendChild(chave);
        row.appendChild(barra);
        row.appendChild(val);
        band.appendChild(row);

        pintarBarra(fill, valor, limite);
    });
}

function renderTicks(tr) {
    if (!tr) return;
    const limite = parseLimite(tr.querySelector(".js-band")?.dataset.limite);

    tr.querySelectorAll(".background .tick").forEach(function (tick) {
        const dados = parseBanda(tick.dataset.resultado);
        const dia = tick.dataset.dia || "";
        const data = tick.dataset.data || "";

        if (!dados) {
            tick.classList.add("x");
            tick.dataset.tip = data ? data + " — sem dado" : dia + " — sem dado";
            return;
        }

        let ruim = false;
        if (limite) {
            const pior = Math.min(dados.rx, dados.tx);
            if (pior < limite * 0.8) ruim = true;
        }
        tick.classList.add(ruim ? "n" : "ok");
        tick.dataset.tip = data +
            " — RX: " + dados.rx.toFixed(1) +
            " | TX: " + dados.tx.toFixed(1) + " Mbps";
    });
}

function segmentoAtual() {
    const ativo = document.querySelector(".seg-btn.active");
    return ativo ? ativo.dataset.seg : "all";
}

function filterTable() {
    const input = document.getElementById("search");
    const filtro = input ? limpaAcentos(input.value.toLowerCase().trim()) : "";
    const seg = segmentoAtual();

    const table = document.getElementById("dataTable");
    if (!table) return;
    const tr = table.tBodies[0].querySelectorAll("tr.linha");

    let visiveis = 0;
    for (let i = 0; i < tr.length; i++) {
        const nome = limpaAcentos((tr[i].id || "").toLowerCase());
        const bateNome = !filtro || nome.indexOf(filtro) > -1;

        const r = tr[i].dataset.r;
        const bloqueado = tr[i].textContent.includes("BLOQUEADO");

        let bateSeg = true;

        if (seg === "ok") bateSeg = r === "ok";
        else if (seg === "bad") bateSeg = r === "bad" && !bloqueado;

        const mostrar = bateNome && bateSeg;
        tr[i].style.display = mostrar ? "" : "none";
        tr[i].innerHTML.includes("BLOQUEADO")
        if (mostrar) visiveis++;
    }

    const vazio = table.querySelector(".empty-row");
    if (vazio) vazio.hidden = visiveis > 0;
}

function ligarSegmentos() {
    const botoes = document.querySelectorAll(".seg-btn");
    botoes.forEach(function (btn) {
        btn.addEventListener("click", function () {
            botoes.forEach(function (b) { b.classList.remove("active"); });
            btn.classList.add("active");
            filterTable();
        });
    });
}

function atalhoBusca(event) {
    if (event.key !== "/" || event.ctrlKey || event.metaKey || event.altKey) return;
    const alvo = event.target;
    if (alvo && (alvo.tagName === "INPUT" || alvo.tagName === "TEXTAREA")) return;
    const input = document.getElementById("search");
    if (!input) return;
    event.preventDefault();
    input.focus();
    input.select();
}

document.addEventListener("DOMContentLoaded", function () {
    document.querySelectorAll("#dataTable tbody tr.linha").forEach(function (tr) {
        renderBanda(tr);
        renderTicks(tr);
    });
    ligarSegmentos();
    document.addEventListener("keydown", atalhoBusca);
    filterTable();

    var tip = document.getElementById("tick-tip");
    if (!tip) {
        tip = document.createElement("div");
        tip.id = "tick-tip";
        document.body.appendChild(tip);
    }
    var tbody = document.querySelector("#dataTable tbody");
    if (tbody) {
        tbody.addEventListener("mouseover", function (e) {
            var tick = e.target.closest(".tick");
            if (!tick || !tick.dataset.tip) { tip.style.display = "none"; return; }
            tip.textContent = tick.dataset.tip;
            tip.style.display = "block";
            var r = tick.getBoundingClientRect();
            tip.style.left = r.left + r.width / 2 - tip.offsetWidth / 2 + "px";
            tip.style.top = r.top - tip.offsetHeight - 6 + "px";
        });
        tbody.addEventListener("mouseout", function (e) {
            if (e.target.closest(".tick")) tip.style.display = "none";
        });
    }
});
