package com.testeBanda.testador.service;

import com.testeBanda.testador.api.Microtik;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class TesterService {

    private final Microtik microtik;

    @Autowired
    public TesterService(Microtik microtik) {
        this.microtik = microtik;

    }

    public void iniciarTeste(String cidade) {
        if ( microtik.isEmTeste() ){
            microtik.desligar = true;
            log.info(" === TESTE DE BANDA DESLIGADO === ");
            return;
        }

        log.info(" === TESTE DE BANDA SOLICITADO === ");
        this.microtik.testar(cidade);

    }

    public void ligarTesteFalhas(){
        microtik.testarFalha = true;
    }

    public boolean getTesteStatus(){
        return microtik.isEmTeste();
    }

    public String getCidadeEmTeste(){
        return microtik.getCidadeEmTeste();
    }

    public boolean isIniciado(){
        return microtik.isEmTeste();
    }


}
