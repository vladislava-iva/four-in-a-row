:- module(strategy, [choose_column/1, search_depth/1]).

:- use_module(minimax).
:- use_module(knowledge).

% Глубина поиска в полуходах. 5 — быстро, 6–7 — сильнее, но медленнее.
search_depth(5).

% Приоритеты: 1) победа, 2) блокировка, 3) поиск alpha-beta
choose_column(Col) :-
    my_color(Me),
    opponent(Me, Opp),
    board(Grid),
    grid_to_columns(Grid, Cols),
    legal_columns(Cols, Legal),
    Legal \== [],
    search_depth(D),
    (   winning_columns(Cols, Me, [Col|_])
    ->  bot_log('Выигрышный ход: столбец ~w', [Col])
    ;   winning_columns(Cols, Opp, [Col|_])
    ->  bot_log('Блокирую победу соперника в столбце ~w', [Col])
    ;   best_move(Cols, Me, D, Col, Score)
    ->  bot_log('Поиск (глубина ~w): столбец ~w, оценка ~w', [D, Col, Score])
    ;   Legal = [Col|_]
    ).