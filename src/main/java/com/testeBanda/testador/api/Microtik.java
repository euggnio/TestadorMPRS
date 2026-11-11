package com.testeBanda.testador.api;

import com.testeBanda.testador.models.Cidades;
import com.testeBanda.testador.service.CidadeService;
import com.testeBanda.testador.utils.Calculos;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import me.legrange.mikrotik.ApiConnection;
import me.legrange.mikrotik.MikrotikApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
@Getter
@Slf4j
public class Microtik {

    @Value("${testador.ip}")
    public String ip;
    @Value("${testador.senha}")
    public String senha;
    @Value("${testador.usuario}")
    public String usuario;
    @Autowired
    private CidadeService cidadeService;

    @Value("${testador.porcentagemBanda}")
    private double porcentagem;

    public boolean testarFalha = false;
    public boolean emTeste = false;
    public boolean desligar = false;
    private String cidadeEmTeste = "@END";

    //Class única resonsável pelo teste, acima dele o service que gerencia e o controller que liga.
    public void testar(String cidadeId) {
        log.info("MICROTIK == Iniciando processo de teste de banda == ");
        emTeste = true;
        try (ApiConnection api = ApiConnection.connect(this.ip);){
            List<Cidades> cidades;
            cidades = (cidadeId == null || cidadeId.isEmpty()) ?
                    cidadeService.findAll() : List.of(cidadeService.findById(cidadeId));

            if ( testarFalha ) {
                log.info("MICROTIK == Teste das unidades que falharam habilitado == ");
                cidades.removeIf(cidades1 -> cidades1.checkTesteBanda);
            }


            log.info("MICROTIK == Iniciando conexão no testador: " + this.ip + " == ");
            api.login(usuario, senha);

            for (Cidades hostEmTeste : cidades) {
                if ( hostEmTeste.nome.isEmpty() || desligar ) {
                    log.info((desligar ? "MICROTIK == Solictado parada do teste == " : " == Limite de teste atingido =="));
                    desligarTeste();
                    break;
                } else if ( hostEmTeste.getConfig().bloquearTesteBanda ) {
                    log.info("MICROTIK == Host {} bloqueado para teste == ", hostEmTeste.nome);
                }
                //inicia processo de teste
                else {
                    try {
                        cidadeEmTeste = hostEmTeste.nome;
                        log.info("MICROTIK == Iniciado teste em " + hostEmTeste.nome + " == ");
                        testarHosts(hostEmTeste, api);
                        log.info("MICROTIK == Teste finalizado, resultado: " + hostEmTeste.ultimoTesteBanda);
                    } catch (Exception e) {
                        log.error("MICROTIK -- Erro ao testar {} ({}): {}", hostEmTeste.nome, hostEmTeste.ip, e.getMessage());
                        hostEmTeste.checkTesteBanda = false;
                        hostEmTeste.ultimoTesteBanda = " Erro no ultimo teste ";
                    } finally {
                        cidadeService.salvarDadosHost(hostEmTeste);
                    }
                }
            }
        } catch (Exception e) {
            log.error("MICROTIK == Erro geral na conexão com o roteador: {}", e.toString());
        } finally {
            desligarTeste();
        }
    }

    private List<Map<String, String>> testarTransmit(Cidades host, ApiConnection api) throws MikrotikApiException {
        return executarBandwidthTest(host, api, "transmit");
    }

    private List<Map<String, String>> testarReceive(Cidades host, ApiConnection api) throws MikrotikApiException {
        return executarBandwidthTest(host, api, "receive");
    }

    private void desligarTeste(){
        cidadeEmTeste = "@END";
        desligar = false;
        testarFalha = false;
        emTeste = false;
    }

    private List<Map<String, String>> executarBandwidthTest(Cidades host, ApiConnection api, String direction) throws MikrotikApiException {
        String cmd = "/tool/bandwidth-test address=" + host.ip +
                " duration=10s " +
                "direction=" + direction +
                " protocol=" + (host.getConfig().testarUDP ? "udp":"tcp") + " " +
                "user=mprs " +
                "password=" + senha;
        if(host.getConfig().limitarTesteBanda ){
            cmd +=  " local-tx-speed=" + (host.getVelocidadeInteger() +1) +"M " +
                    "remote-tx-speed="+ (host.getVelocidadeInteger() +1)+"M";
        }
        return api.execute(cmd);
    }

    private void testarHosts(Cidades hostEmTeste, ApiConnection api) throws MikrotikApiException {
        double rx = Calculos.calcularMedia(testarTransmit(hostEmTeste,api),"tx-total-average");
        double tx = Calculos.calcularMedia(testarReceive(hostEmTeste,api),"rx-total-average");
        double velocidadeAceitavel = hostEmTeste.getVelocidadeInteger() * porcentagem;
        hostEmTeste.checkTesteBanda = (rx >= velocidadeAceitavel && tx >= velocidadeAceitavel);
        hostEmTeste.ultimoTesteBanda = "RX: " + String.format("%.3f", rx) + " | " + "TX: " + String.format("%.3f", tx);
    }

}