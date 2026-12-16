package br.com.m1000.estoque;

/** Erro de regra de negócio / HTTP com status associado. */
public class RegraException extends RuntimeException {
    private final int status;

    public RegraException(String mensagem, int status) {
        super(mensagem);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
