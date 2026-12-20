:- module(parser, [server_message/3]).

/* DCG-грамматика сообщений сервера «Четыре в ряд».
   Разбирает строки протокола и состояние в формате EDN
   (Clojure pr-str), которое сервер присылает в STATE. */

% ---------- Сообщения протокола ----------
server_message(connected)      --> "CONNECTED", eos.
server_message(welcome(C))     --> "WELCOME ", color(C), eos.
server_message(started)        --> "STARTED", eos.
server_message(player_joined)  --> "PLAYER_JOINED", eos.
server_message(player_left)    --> "PLAYER_LEFT", eos.
server_message(win(C))         --> "WIN ", color(C), eos.
server_message(draw)           --> "DRAW", eos.
server_message(bye)            --> "BYE", eos.
server_message(error(Text))    --> "ERROR ", rest(Cs), eos,
                                   { string_codes(Text, Cs) }.
% Состояние: с префиксом (рассылка) и без (ответ на команду STATE)
server_message(state(map(KV))) --> "STATE ", edn(map(KV)), eos.
server_message(state(map(KV))) --> edn(map(KV)), eos.

color(red)    --> "RED".
color(yellow) --> "YELLOW".

% ---------- Общие нетерминалы ----------
eos([], []).

rest([C|Cs]) --> [C], rest(Cs).
rest([])     --> [].

% ---------- Подмножество EDN ----------
edn(V) --> ws, edn_value(V), ws.

edn_value(map(Ps)) --> "{", edn_pairs(Ps), "}".
edn_value(vec(Xs)) --> "[", edn_items(Xs), "]".
edn_value(str(S))  --> "\"", str_body(Cs), "\"", { string_codes(S, Cs) }.
edn_value(kw(K))   --> ":", ident(Cs), { atom_codes(K, Cs) }.
edn_value(nil)     --> "nil", not_ident.

edn_pairs([K-V|Ps]) --> edn(K), edn(V), !, edn_pairs(Ps).
edn_pairs([])       --> [].

edn_items([X|Xs]) --> edn(X), !, edn_items(Xs).
edn_items([])     --> [].

str_body([C|Cs]) --> [C], { C \== 0'" }, !, str_body(Cs).
str_body([])     --> [].

ident([C|Cs]) --> [C], { ident_char(C) }, !, ident(Cs).
ident([])     --> [].

% не должно идти идентификатора сразу после nil
not_ident(S, S) :- ( S = [C|_] -> \+ ident_char(C) ; true ).

% запятая в EDN — разделитель, как пробел
ws --> [C], { ws_char(C) }, !, ws.
ws --> [].

ws_char(32).
ws_char(9).
ws_char(10).
ws_char(13).
ws_char(44).

ident_char(C) :- code_type(C, alnum).
ident_char(0'-).
ident_char(0'_).
ident_char(0'?).
ident_char(0'!).