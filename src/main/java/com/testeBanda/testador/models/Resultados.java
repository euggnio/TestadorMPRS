package com.testeBanda.testador.models;


import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Getter
@NoArgsConstructor
public class Resultados {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private LocalDateTime dataTeste;
    private String resultado;
    @JsonIgnore
    @ManyToOne
    private Cidades cidade;

    public Resultados(LocalDateTime dataTeste  , String resultado, Cidades cidades) {
        this.cidade = cidades;
        this.dataTeste = dataTeste;
        this.resultado = resultado;
    }

    public String getDia(){
        return this.dataTeste.getDayOfMonth() + "/" + this.dataTeste.getMonthValue();

    }

    public String getDataFormatada(){
        return String.format("%02d/%02d/%04d %02d:%02d",
                dataTeste.getDayOfMonth(), dataTeste.getMonthValue(), dataTeste.getYear(),
                dataTeste.getHour(), dataTeste.getMinute());
    }
}
