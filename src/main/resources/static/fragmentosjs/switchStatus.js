/* ============================================================
   switchStatus.html → switchStatus.js (script clássico)
   Extraído do template. Depende dos globals de javascript.js
   (nenhum) e das funções do próprio arquivo.
   ============================================================ */

let info = {};

function pegarStatusPorGet() {
    let ip = document.getElementById("switchIP").value;
    const url = "/snmpSwitch/" + ip;
    fetch(url)
        .then(res => res.json())
        .then(status => {
            console.log(status)

            montaPagina(status, ip)

            info = status; // acessar dados fora
        })
        .catch(err => console.error('Erro ao buscar status:', err));
}

function montaPagina(statusSwitch, ip) {
    const conteudo = document.getElementById("conteudoStatus")
    conteudo.replaceChildren()

    const portsDisplay = document.createElement('div');
    portsDisplay.classList.add("portsDisplay")

    const portsInfo = document.createElement('div');
    portsInfo.id = "portsInfo"

    const title = document.createElement('h1');
    const subtitle = document.createElement('h3');
    title.classList.add("title")
    subtitle.classList.add("subtitle")

    title.innerText = statusSwitch.name
    subtitle.innerText = "(" + ip + ")"

    if (statusSwitch.interfaces.length > 30) {
        portsDisplay.classList.add("switch48")
    }

    statusSwitch.interfaces.forEach(i => {
        let port = document.createElement('div');
        port.classList.add("port")
        i.status == 1 ? port.classList.add("port-up") : true

        let portCard = document.createElement('div');
        portCard.classList.add("port-card")
        portCard.append(makeTable(i, "card-table"))

        port.innerText = i.index

        portsDisplay.append(port)
        port.append(portCard)
    })

    conteudo.append(title)
    conteudo.append(subtitle)
    conteudo.append(portsDisplay)
    conteudo.append(portsInfo)

    conteudo.append(makeTable(statusSwitch, "info-table"))

}

function makeTable(vals, classe) {
    let table = document.createElement('table');
    table.id = "dataTable"
    table.classList.add(classe)

    let tbody = document.createElement('tbody');

    Object.entries(vals).forEach(i => {
        if (i[0] == "interfaces") return;

        let tr = document.createElement('tr');
        let td1 = document.createElement('td');
        let td2 = document.createElement('td');

        td1.classList.add("table-key")
        td2.classList.add("table-value")

        td1.innerText = i[0].charAt(0).toUpperCase() + i[0].slice(1)
        td2.innerText = i[1]

        if (i[0] == "status") {
            td2.innerText = i[1] == 1 ? "UP" : "DOWN"
            td2.style.color = i[1] == 1 ? "green" : "red"
            td2.style.fontWeight = "bold"
        }

        tr.append(td1)
        tr.append(td2)
        tbody.append(tr)
    })

    table.append(tbody)

    return table
}

function setasTeclado(e) {
    if (e.code === 'Enter' || e.code === 'NumpadEnter') {
        pegarStatusPorGet();
    }
}
document.addEventListener('keyup', setasTeclado);
