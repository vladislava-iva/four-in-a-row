:- use_module(library(plunit)).
:- use_module(parser).
:- use_module(minimax).

:- begin_tests(parser).

test(welcome) :-
    string_codes("WELCOME RED", Cs),
    phrase(server_message(welcome(red)), Cs).

test(win) :-
    string_codes("WIN YELLOW", Cs),
    phrase(server_message(win(yellow)), Cs).

test(error_text, [true(T == "Column is full")]) :-
    string_codes("ERROR Column is full", Cs),
    phrase(server_message(error(T)), Cs).

test(state_with_prefix) :-
    string_codes("STATE {:players {}, :board [[nil nil]], :current-player :red, :status :waiting, :winner nil}", Cs),
    phrase(server_message(state(map(_))), Cs).

test(state_without_prefix) :-
    string_codes("{:players {}, :board [[nil :red]], :current-player :red, :status :playing, :winner nil}", Cs),
    phrase(server_message(state(map(_))), Cs).

:- end_tests(parser).

:- begin_tests(minimax).

test(vertical_win_found) :-
    Cols = [[red, red, red], [], [], [], [], [], []],
    winning_columns(Cols, red, [0]).

test(horizontal_win_found) :-
    Cols = [[red], [red], [red], [], [], [], []],
    winning_columns(Cols, red, [3]).

test(search_takes_win, [true(C == 3)]) :-
    Cols = [[red], [red], [red], [], [], [], []],
    best_move(Cols, red, 3, C, _).

test(search_blocks_threat, [true(C == 3)]) :-
    Cols = [[red], [red], [red], [], [], [], []],
    best_move(Cols, yellow, 3, C, _).

:- end_tests(minimax).