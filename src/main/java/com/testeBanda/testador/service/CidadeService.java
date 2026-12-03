package com.testeBanda.testador.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.testeBanda.testador.api.NagiosAPI;

import com.testeBanda.testador.models.enums.CategoriaChilds;
import com.testeBanda.testador.models.Child;
import com.testeBanda.testador.models.Cidades;
import com.testeBanda.testador.repository.CidadesRepository;
import com.testeBanda.testador.repository.ResultadosRepository;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MarkerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
public class CidadeService {

    @Autowired
    private CidadesRepository cidadesRepository;
    @Autowired
    private ResultadosRepository resultadosRepository;
    @Autowired
    private NagiosAPI nagiosAPI;

    @Transactional
    public void salvarDadosHost(Cidades host) {
        Cidades cidade = cidadesRepository.findById(host.nome).orElseThrow();
        LocalDateTime now = LocalDateTime.now();
        cidade.addResultado(now, host.ultimoTesteBanda);
        cidade.ultimoTesteBanda = host.ultimoTesteBanda;
        cidade.checkTesteBanda = host.checkTesteBanda;
        cidade.dataUltimoTeste = (now.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));
        cidadesRepository.save(cidade);
        resultadosRepository.deleteExcedentes(cidade.getNome());
        log.info(MarkerFactory.getMarker("WARN"), "Cidade nova salva com sucesso {}", cidade.getNome());
    }

    public List<Cidades> findAll() {
        return cidadesRepository.findAll();
    }

    @Transactional
    public void pegarChildsNagios(Cidades cidade) {
        Cidades c = findById(cidade.getNome());
        //essa linha abaixo me custou 1h e 30m
        c.getChilds().clear();

        JsonNode data = nagiosAPI.pegarCidadeNagios(c.getNagiosID());
        JsonNode services = data.get("services");
        JsonNode childs = data.get("child_hosts");
        if(services != null) {
            for (JsonNode service : services) {
                Child serviceChild = new Child();
                serviceChild.setNome(service.asText());
                serviceChild.setCidade(c);
                serviceChild.setCategoria(CategoriaChilds.LINK);
                System.out.println(serviceChild.getNome());
                c.childs.add(serviceChild);
            }
        }
        else{
            System.out.println(MarkerFactory.getMarker("WARN"));
        }

        if(childs != null) {
            for (JsonNode child : childs) {
                Child childHost = new Child();
                childHost.setNome(child.asText());
                childHost.setCidade(c);
                childHost.setCategoria(childHost.getNome().startsWith("SW") ? CategoriaChilds.SWITCH : CategoriaChilds.AP);
                System.out.println(childHost.getNome());
                c.childs.add(childHost);
            }
        }
        else{
            System.out.println(cidade.getNagiosID() + " sem childs");
        }

        cidadesRepository.save(c);
    }

    public Cidades findById(String id) {
        return  cidadesRepository.findById(id).orElseThrow();
    }

    public Optional<Cidades> findByIdOptional(String id) {
        return  cidadesRepository.findById(id);
    }

    public Cidades findByNagios(String nagiosId) {
        Optional<Cidades> cid = cidadesRepository.findByNagiosIDEqualsIgnoreCase(nagiosId);

        if(cid.isPresent()){
            return cid.get();
        }else{
            return null;
        }

    }

    public void salvarCidade(Cidades cidade) {
        if(!cidade.velocidade.contains("Mbps")){
            cidade.setVelocidade(Integer.parseInt(cidade.getVelocidade()) +" Mbps");
        }
        log.info("Cidade foi modificada ou adicionada: " + cidade.getNome());
        cidadesRepository.save(cidade);
    }

    public void apagarCidade(String id) {
        log.info("Cidade apagada {}", id);
        cidadesRepository.deleteById(id);
    }

}