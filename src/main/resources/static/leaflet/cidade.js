export class Cidade {
    constructor(cidade,dadosSnmp) {
        this.nome = cidade.nome;
        this.cidade = cidade;
        const coordenadas = this.pegarCoordenadas(cidade);
        this.latitude = coordenadas.latitude;
        this.longitude = coordenadas.longitude;
        this.dispositivos = Array.isArray(cidade.dispositivos) ? cidade.dispositivos : [];
        this.rx = dadosSnmp?.rx;
        this.tx = dadosSnmp?.tx;
    }

    pegarCoordenadas(cidade) {
        if (!cidade.coordenadas) {
            return { latitude: 0, longitude: 0 };
        }

        const coordenadas = cidade.coordenadas.split(",");

        const latitude = Number(coordenadas[0]);
        const longitude = Number(coordenadas[1]);
        if (
            !Number.isFinite(latitude) ||
            !Number.isFinite(longitude)
        ) {
            console.warn("Coordenadas inválidas:", cidade.nome);

            return { latitude: null, longitude: null };
        }

        return { latitude, longitude };
    }

    getToolTip(){
       return `
            <div class="cidade-tooltip">
                <strong>${this.nome}</strong>
                <br>
                <small>IP: ${this.cidade.ip ?? 'N/A'}</small>
                <hr>
                <span>Velocidade: ${this.cidade.velocidade ?? 'N/A'}</span>
                <br>
                <span>Último teste de banda: ${this.cidade.ultimoTesteBanda ?? 'N/A'}</span>
                <br>
                <span>RX: ${this.rx ?? 'N/A'}</span>
                <span>TX: ${this.tx ?? 'N/A'}</span>
            </div>
        `
    }

    painel(){
        const dispositivos = Array.isArray(this.cidade.dispositivos) ? this.cidade.dispositivos : [];
        const linhasDispositivos = dispositivos.length > 0
            ? dispositivos.map((disp) => `
                <tr>
                    <td>${disp.ip ?? 'N/A'}</td>
                    <td>${disp.nome ?? 'N/A'}</td>
                    <td>${disp.descricao ?? 'N/A'}</td>
                    <td>${disp.usuario ?? 'N/A'}</td>
                    <td>${disp.ultimaVarredura ?? 'N/A'}</td>
                </tr>
            `).join('')
            : `
                <tr>
                    <td colspan="5">Nenhum dispositivo cadastrado para esta cidade.</td>
                </tr>
            `;
        return `
            <div class="cidade-container">

                <div class="cidade-container-header">
                    <div>
                        <span>${this.cidade.nome}</span>
                        <br>
                        <small>${this.cidade.ip ?? 'N/A'}</small>
                    </div>
                    <button type="button" data-aba="resumo">Resumo</button>
                    <button type="button" data-aba="quedas">Quedas</button>
                    <button type="button" data-aba="dispositivos">Dispositivos</button>
                </div>


                <div id="resumo">
                    <h3>Informações gerais</h3>

                    <p><strong>Código:</strong> ${this.cidade.codigo ?? 'N/A'}</p>
                    <p><strong>IP:</strong> ${this.cidade.ip ?? 'N/A'}</p>
                    <p><strong>Intranet:</strong> ${this.cidade.intra ?? 'N/A'}</p>
                    <p><strong>Velocidade:</strong> ${this.cidade.velocidade ?? 'N/A'}</p>
                    <p><strong>Coordenadas:</strong> ${this.cidade.coordenadas}</p>
                    <p><strong>Notação:</strong> ${this.cidade.notacao ?? 'N/A'}</p>
                    <p><strong>VLANs:</strong> ${this.cidade.vlans ?? 'N/A'}</p>

                    <h3>Monitoramento</h3>

                    <p><strong>Nagios:</strong> ${this.cidade.nagiosID ?? 'N/A'}</p>
                    <p><strong>SmokePing:</strong> ${this.cidade.smokeID ?? 'N/A'}</p>
                    <p><strong>Cacti:</strong> ${this.cidade.cacti ?? 'N/A'}</p>
                    <p><strong>Última varredura:</strong> ${this.cidade.ultimaVarredura ?? 'N/A'}</p>

                    <h3>Teste de banda</h3>

                    <p><strong>Último teste:</strong> ${this.cidade.ultimoTesteBanda ?? 'N/A'}</p>
                    <p><strong>Data:</strong> ${this.cidade.dataUltimoTeste ?? 'N/A'}</p>
                    <p><strong>Verificação:</strong> ${this.cidade.checkTesteBanda ? 'Habilitada' : 'Desabilitada'}</p>

                    <h3>Dispositivos filhos (${this.cidade.childs?.length ?? 0})</h3>
                    <div class="childs-container">
                        ${(this.cidade.childs ?? []).map(child => `
                        <div class="child-item">
                            <strong>${child.nome ?? child.hostName ?? child.host_name ?? 'Sem nome'}</strong>
                            <p>IP: ${child.ip ?? child.address ?? 'N/A'}</p>
                        </div>
                        `).join('') || '<p>Nenhum filho cadastrado.</p>'}
                    </div>
                </div>


                <div id="quedas">
                    <h3>Resumo de quedas</h3>
                    <p id="quedas-total">Total: 0 quedas</p>
                    <table>
                        <thead>
                            <tr>
                                <th>Data</th>
                                <th>Descrição</th>
                                <th>Categoria</th>
                                <th>Tempo Fora</th>
                                <th>Energia</th>
                            </tr>
                        </thead>
                        <tbody id="quedas-corpo">
                            <tr>
                                <td colspan="5">Clique na aba Quedas para carregar.</td>
                            </tr>
                        </tbody>
                    </table>
                </div>
                
                
                <div id="dispositivos">
                    <h3>Dispositivos cadastrados (${dispositivos.length})</h3>
                    <table>
                        <thead>
                            <tr>
                                <th>IP</th>
                                <th>Nome</th>
                                <th>Descrição</th>
                                <th>Usuário</th>
                                <th>Última varredura</th>
                            </tr>
                        </thead>
                        <tbody>
                            ${linhasDispositivos}
                        </tbody>
                    </table>
                </div>

            </div>
        `;

    }

}