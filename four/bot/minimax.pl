:- module(minimax, [
    opponent/2, grid_to_columns/2, legal_columns/2, drop/5,
    winning_columns/3, best_move/5
]).

/* Игровая логика и поиск.
   Доска представлена как список из 7 столбцов,
   каждый столбец — список фишек снизу вверх (red | yellow).
   Поиск: negamax с alpha-beta отсечением (эквивалент minimax + alpha-beta). */

:- dynamic windows_cache/1.

opponent(red, yellow).
opponent(yellow, red).

% ---------- Представление доски ----------
% Grid: 6 строк сверху вниз, каждая строка — 7 ячеек (empty | red | yellow)
grid_to_columns(Grid, Cols) :-
    reverse(Grid, BottomFirst),
    numlist(0, 6, Idx),
    maplist(column_of(BottomFirst), Idx, Cols).

column_of(BottomFirst, C, Col) :-
    maplist(nth0(C), BottomFirst, Cells),
    exclude(==(empty), Cells, Col).

% Порядок перебора: от центра к краям (улучшает отсечения)
move_order([3, 2, 4, 1, 5, 0, 6]).

legal_columns(Cols, Moves) :-
    move_order(Order),
    include(can_drop(Cols), Order, Moves).

can_drop(Cols, C) :-
    nth0(C, Cols, Col),
    length(Col, H),
    H < 6.

% Бросить фишку P в столбец C; R — номер строки снизу
drop(Cols, C, P, NewCols, R) :-
    nth0(C, Cols, Col),
    length(Col, R),
    append(Col, [P], Col2),
    nth0(C, Cols, _, Rest),
    nth0(C, NewCols, Col2, Rest).

board_full(Cols) :-
    forall(member(Col, Cols), length(Col, 6)).

% ---------- Проверка победы (только 4 линии через последнюю фишку) ----------
cell_is(Cols, C, R, P) :-
    C >= 0, C =< 6, R >= 0, R =< 5,
    nth0(C, Cols, Col),
    nth0(R, Col, P).

run_length(Cols, C, R, DC, DR, P, N) :-
    C1 is C + DC,
    R1 is R + DR,
    (   cell_is(Cols, C1, R1, P)
    ->  run_length(Cols, C1, R1, DC, DR, P, N0),
        N is N0 + 1
    ;   N = 0
    ).

wins(Cols, C, R, P) :-
    member(DC-DR, [1-0, 0-1, 1-1, 1-(-1)]),
    run_length(Cols, C, R, DC, DR, P, N1),
    NDC is -DC, NDR is -DR,
    run_length(Cols, C, R, NDC, NDR, P, N2),
    N1 + N2 + 1 >= 4, !.

% Столбцы, в которые игрок P выигрывает немедленно
winning_columns(Cols, P, Cs) :-
    legal_columns(Cols, Legal),
    findall(C,
            ( member(C, Legal),
              drop(Cols, C, P, New, R),
              wins(New, C, R, P) ),
            Cs).

% ---------- Оценочная функция ----------
% Все 69 окон 4-клеточных линий (вычисляются один раз при загрузке)
raw_window([C0-R0, C1-R1, C2-R2, C3-R3]) :-
    between(0, 6, C0), between(0, 5, R0),
    member(DC-DR, [1-0, 0-1, 1-1, 1-(-1)]),
    C1 is C0 + DC, R1 is R0 + DR,
    C2 is C1 + DC, R2 is R1 + DR,
    C3 is C2 + DC, R3 is R2 + DR,
    forall(member(X-Y, [C0-R0, C1-R1, C2-R2, C3-R3]), in_board(X, Y)).

in_board(C, R) :- C >= 0, C =< 6, R >= 0, R =< 5.

:- findall(W, raw_window(W), Ws), assertz(windows_cache(Ws)).

% Оценка с точки зрения игрока P (он сейчас ходит)
eval(Cols, P, Score) :-
    opponent(P, Q),
    windows_cache(Ws),
    foldl(window_acc(Cols, P, Q), Ws, 0, S0),
    nth0(3, Cols, Center),
    include(==(P), Center, CP), length(CP, NCP),
    include(==(Q), Center, CQ), length(CQ, NCQ),
    Score is S0 + 3 * (NCP - NCQ).

window_acc(Cols, P, Q, W, Acc0, Acc) :-
    maplist(cell_color(Cols), W, Colors),
    include(==(P), Colors, Ps), length(Ps, NP),
    include(==(Q), Colors, Qs), length(Qs, NQ),
    window_value(NP, NQ, V),
    Acc is Acc0 + V.

cell_color(Cols, C-R, Color) :-
    nth0(C, Cols, Col),
    (   nth0(R, Col, X) -> Color = X ; Color = empty ).

% Окно «открыто» только для одной стороны
window_value(NP, 0, V) :- NP > 0, !, pattern(NP, V).
window_value(0, NQ, V) :- NQ > 0, !, pattern(NQ, V0), V is -V0.
window_value(_, _, 0).

pattern(4, 100000).
pattern(3, 50).
pattern(2, 10).
pattern(1, 1).

% ---------- Negamax с alpha-beta ----------
% ab(+Cols, +P, +Depth, +Alpha, +Beta, -Value)
ab(Cols, P, 0, _, _, V) :- !,
    eval(Cols, P, V).
ab(Cols, P, D, A, B, V) :-
    legal_columns(Cols, Moves),
    (   Moves == []
    ->  V = 0
    ;   ab_moves(Moves, Cols, P, D, A, B, -1000000000, V)
    ).

ab_moves([], _, _, _, _, _, Best, Best).
ab_moves([C|Cs], Cols, P, D, A, B, Best0, Best) :-
    drop(Cols, C, P, Cols2, R),
    child_value(Cols2, C, R, P, D, A, B, V),
    Best1 is max(Best0, V),
    A1 is max(A, Best1),
    (   A1 >= B
    ->  Best = Best1                      % отсечение β
    ;   ab_moves(Cs, Cols, P, D, A1, B, Best1, Best)
    ).

% Значение хода C игрока P (с точки зрения P)
child_value(Cols2, C, R, P, D, A, B, V) :-
    (   wins(Cols2, C, R, P)
    ->  V is 100000 + D                   % быстрая победа ценнее
    ;   board_full(Cols2)
    ->  V = 0                             % ничья
    ;   opponent(P, Q),
        D1 is D - 1,
        NA is -B, NB is -A,
        ab(Cols2, Q, D1, NA, NB, V0),
        V is -V0
    ).

% Лучший ход в корне; Depth — общее число полуходов (включая текущий)
best_move(Cols, P, D, BestCol, BestVal) :-
    legal_columns(Cols, Moves),
    Moves \== [],
    root_loop(Moves, Cols, P, D, -1000000000, none, BestCol, BestVal),
    BestCol \== none.

root_loop([], _, _, _, Best, Col, Col, Best).
root_loop([C|Cs], Cols, P, D, Best0, Col0, BestCol, BestVal) :-
    drop(Cols, C, P, Cols2, R),
    child_value(Cols2, C, R, P, D, Best0, 1000000000, V),
    (   V > Best0
    ->  Best1 = V, Col1 = C
    ;   Best1 = Best0, Col1 = Col0
    ),
    root_loop(Cs, Cols, P, D, Best1, Col1, BestCol, BestVal).