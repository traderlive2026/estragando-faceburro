# Estragando e Faceburro

Um app Android com um ícone só, que se chama **Estragando** quando está no Instagram e **Faceburro** quando está no Facebook (páginas oficiais).
Dentro dele, o botão no alto troca de um para o outro.

- Esconde publicações patrocinadas e não fala com servidores de propaganda.
- No alto, um ícone para cada rede: Estragando (Instagram), Faceburro (Facebook), X e YouTube.
- Quando um vídeo toca no Instagram, no Facebook ou no X, aparece "Baixar vídeo" (vai para Downloads). No X dá para escolher a resolução; a maior vem marcada. No YouTube o app pergunta as resoluções (até 1080p), baixa a escolhida em várias conexões, continua com o app fechado e salva em Downloads/YouTube.
- No YouTube os anúncios são retirados antes de o vídeo tocar.
- O app não vê nem guarda senhas; só usa conexão protegida.
- Registra para o dono apenas o @ que a pessoa escreveu e o tempo de uso, e avisa isso na primeira abertura.

Montar: `./montar.sh` (precisa da chave em `../chaves`). Lançar versão: mudar `versao=` em `gradle.properties`.

O download do YouTube usa o [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), de código aberto (licença GPL-3.0); por isso este código também fica público sob a GPL-3.0.
