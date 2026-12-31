# Estragando e Faceburro

Um app Android com dois ícones: **Estragando** abre o Instagram e **Faceburro** abre o Facebook, pelas páginas oficiais.
Dentro dele, o botão no alto troca de um para o outro.

- Esconde publicações patrocinadas e não fala com servidores de propaganda.
- Quando um vídeo toca, aparece "Baixar vídeo" (vai para Downloads).
- O app não vê nem guarda senhas; só usa conexão protegida.
- Registra para o dono apenas o @ que a pessoa escreveu e o tempo de uso, e avisa isso na primeira abertura.

Montar: `./montar.sh` (precisa da chave em `../chaves`). Lançar versão: mudar `versao=` em `gradle.properties`.
