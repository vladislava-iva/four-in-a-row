:- module(knowledge, [
    reset_knowledge/0, set_fact/1, apply_state/1, is_my_turn/0,
    print_board/0, bot_log/2, register_error/1,
    board/1, my_color/1, game_status/1, current_player/1,
    winner/1, player_count/1, bot_name/1
]).

/* База фактов: состояние партии, известное боту.
   Обновляется только по сообщениям сервера. */

:- dynamic board/1, my_color/1, game_status/1, current_player/1,
           winner/1, player_count/1, bot_name/1, error_count/1.

reset_knowledge :-
    retractall(board(_)),
    retractall(my_color(_)),
    retractall(game_status(_)),
    retractall(current_player(_)),
    retractall(winner(_)),
    retractall(player_count(_)),
    retractall(error_count(_)).

% Заменить факт: удалить старое значение и добавить новое
set_fact(Fact) :-
    functor(Fact, Name, Arity),
    functor(Head, Name, Arity),
    retractall(Head),
    assertz(Fact).

is_my_turn :-
    my_color(Me),
    current_player(Me),
    game_status(playing).

% ---------- Применение состояния из STATE ----------
apply_state(map(Pairs)) :-
    forall(member(K-V, Pairs), apply_field(K, V)).

apply_field(kw(board), vec(Rows)) :- !,
    maplist(row_to_list, Rows, Grid),
    set_fact(board(Grid)).
apply_field(kw('current-player'), kw(C)) :- !,
    set_fact(current_player(C)).
apply_field(kw(status), kw(S)) :- !,
    set_fact(game_status(S)).
apply_field(kw(winner), nil) :- !,
    set_fact(winner(none)).
apply_field(kw(winner), kw(W)) :- !,
    set_fact(winner(W)).
apply_field(kw(players), map(Ps)) :- !,
    length(Ps, N),
    set_fact(player_count(N)),
    forall(member(_-map(PP), Ps), sync_my_color(PP)).
apply_field(_, _).

% Свой цвет определяем по имени бота в списке игроков
sync_my_color(PP) :-
    (   member(kw(name)-str(N), PP),
        atom_string(A, N),
        bot_name(A),
        member(kw(color)-kw(C), PP)
    ->  set_fact(my_color(C))
    ;   true
    ).

row_to_list(vec(Cells), Row) :-
    maplist(cell_value, Cells, Row).

cell_value(nil, empty).
cell_value(kw(C), C).

% ---------- Журнал и вывод ----------
bot_log(Fmt, Args) :-
    format("[BOT] "),
    format(Fmt, Args),
    nl,
    flush_output.

print_board :-
    (   board(Grid)
    ->  nl,
        forall(member(Row, Grid),
               ( forall(member(X, Row),
                        ( symbol(X, S), format("~w ", [S]) )),
                 nl )),
        format(" 1 2 3 4 5 6 7~n")
    ;   true
    ).

symbol(empty,  '.').
symbol(red,    'R').
symbol(yellow, 'Y').

% ---------- Счётчик ошибок сессии ----------
register_error(N) :-
    (   retract(error_count(C0)) -> true ; C0 = 0 ),
    N is C0 + 1,
    assertz(error_count(N)).