/* ============================================================
   paginaGrafico.js — Página Dados (grafico.html)
   Extraído do script inline do template. Depende das injeções
   Thymeleaf (quedas/dados/eventos) declaradas antes deste
   arquivo e dos globals de graficos.js / graficosCalendario.js.
   ============================================================ */

quedas = quedas.filter(q => !temEventoNoDia(q));

// ***  Gráficos Calendário  ***

function fazDropCidades(){
    let select = document.getElementById("seletorCidade")
    cidades.sort().forEach(cid => {
        let elem = document.createElement('option')
        elem.value = elem.innerText = cid
        select.appendChild(elem)
    })
}

const inputCidade = document.getElementById("seletorCidade")
const dropAno = document.getElementById("dropAno");
const total = document.getElementById("total")

dropAno.addEventListener('change', () => {
    window.location.pathname = "/grafico/" + dropAno.value
})

const anoStr = parseInt(window.location.pathname.slice(-4))
let anoAtual = new Date().getFullYear()

if(!Number.isNaN(anoStr)){anoAtual = anoStr}

total.innerText = "Total de quedas no ano: " + quedas.filter(q => q.data.substring(0,4) == anoAtual).length

fazGraficoQntQuedasTodas(document.getElementById('chartQuedasPorDia'), quedas, anoAtual)
fazGraficoEstatisticas(document.getElementById("stats"), quedas, anoAtual)
fazGraficoQntPorTempo(document.getElementById("tempos"), quedas, anoAtual)
novaCidade(cidadeAleatoria(), anoAtual)

inputCidade.addEventListener('change', () => {
    let cid = inputCidade.value === '' ? cidadeAleatoria() : inputCidade.value

    novaCidade(cid, anoAtual)
})
