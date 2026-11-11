package com.testeBanda.testador.models;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;

import java.util.Stack;


@Getter
public class ResultadosSnmp {

    private String ip;
    private int velocidade;
    private Stack<double[]> dados = new Stack<>();
    private Stack<double[]> dadosHistorico = new Stack<>();
    private double rx;
    private double tx;
    private double loss;
    private String smokeID;
    public String interfaceAtualDebug;
    public String interfaceIndexDebug;
    private String interfaceWan;
    private String interfaceLan;
    private String cpuMinAverage;
    private String uptime;


    public String debugCiclo;

    private int maxCiclosHistorico;
    private int maxCiclos;
    private int ciclosContadorHistorico = 0;

    public ResultadosSnmp(String ip, int velocidade, String smokeID, String interfaceWan, String interfaceLan, int maxCiclosHistorico, int maxCiclos) {
        this.smokeID = smokeID;
        this.ip = ip;
        this.velocidade = velocidade;
        this.interfaceWan = interfaceWan;
        this.interfaceLan = interfaceLan;
        this.maxCiclosHistorico = maxCiclosHistorico;
        this.maxCiclos = maxCiclos;
    }

    public void adicionaDados(double[] valores, String cpuMinAverage, String uptime) {
        this.dados.add(valores);
        this.cpuMinAverage = cpuMinAverage;
        this.uptime = uptime;
    }

    public void adicionarLoss(double loss ){
        this.loss = loss;
    }

    public void calcularMediaEAtualizarHistorico() {
        rx = Math.round(dados.stream().mapToDouble(d -> d[0]).average().orElse(0) * 100.0) / 100.0;
        tx = Math.round(dados.stream().mapToDouble(d -> d[1]).average().orElse(0) * 100.0) / 100.0;

        this.ciclosContadorHistorico++;
        if (this.ciclosContadorHistorico >= maxCiclos) {
            dadosHistorico.add(new double[]{rx,tx});
            ciclosContadorHistorico = 0;
        }
    }


    public void ajustarPilha() {
        System.out.println(
                "IP: " + ip +
                        " | Dados: " + dados.size() + "/" + maxCiclos +
                        " | Histórico: " + dadosHistorico.size() + "/" + maxCiclosHistorico);
        if(this.dadosHistorico.size() >= maxCiclosHistorico){
            this.dadosHistorico.removeFirst();
        }
        if(this.dados.size() >= maxCiclos){
            this.dados.removeFirst();
        }
    }

    @JsonIgnore
    public int getterInterfaceWanID(){
        return Integer.parseInt(this.interfaceWan);
    }

}
