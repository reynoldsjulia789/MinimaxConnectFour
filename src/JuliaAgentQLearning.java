import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class JuliaAgentQLearning implements Agent
{
    private static final double _maxExplorationRate = 0.55;
    private static final double _maxMissRate        = 0.75;        // miss 75% of sneaky threats at low skill lvls

    // lowest score weight and average score weight should add up to 1
    private static final double _lowestScoreWeight  = 0.3;
    private static final double _averageScoreWeight = 0.7;

    private final int    _skillLvl;
    private final int    _skillMidpoint;
    private final double _missChance;
    private final double _explorationChance;

    private final List<WindowMoveRecord> _moveHx = new ArrayList<>();
    private final Random                 _random = new Random();

    private record WindowMoveRecord (String canonicalState, int canonicalCol) {}

    public JuliaAgentQLearning(int skillLvl)
    {
        this._skillLvl          = skillLvl;

        int skillMin            = InputHandler.getMinDepth();
        int skillMax            = InputHandler.getMaxDepth();
        this._skillMidpoint     = skillMin + ((skillMax - skillMin) / 2);

        double missStepSize     = _maxMissRate / Math.max(1, (_skillMidpoint - skillMin));
        this._missChance        = (_skillLvl >= _skillMidpoint) ? 0 : (_skillMidpoint - _skillLvl) * missStepSize;

        double skillProgress    = (double) (_skillLvl - skillMin) / Math.max(1, (skillMax - skillMin));
        this._explorationChance = Math.max(0.0, ((1 - skillProgress) * _maxExplorationRate));
    }

    /**
     * @return the name shown in the game log, results.csv, and the game over banner
     */
    @Override
    public String getName() {
        return "Julia's Agent (Q-Learning)";
    }

    /**
     * @return the agent's skill level
     */
    public int getSkillLevel()
    {
        return this._skillLvl;
    }

    /**
     * Chooses the column to drop a disc into.
     * .
     * Runs on a background thread, so a slow search won't freeze the window.
     * The board is a COPY of the game board, so it is safe to modify while searching
     * (e.g. place a disc, recurse, then remove it).
     * .
     * Board layout: board[row][col], where row 0 is the TOP row and gravity pulls toward the last row.
     * Each slot is null (empty), Disc.RED, or Disc.YELLOW.
     * Use board.length and board[0].length for the size.
     * .
     * Helpers:
     * - me.opponent(): the other side's color
     * - InputHandler.isWinningMove(board, row, col): did the disc at (row, col) make four in a row?
     * - InputHandler.isBoardFull(board): is the game a draw?
     * - InputHandler.copyGrid(board): deep copy of a board
     *
     * @param board a copy of the current board state
     * @param me    the color this agent is playing this game (the maximizing player)
     * @return the column (0 to cols - 1) to place the disc in; must not be full, or the agent forfeits
     */
    @Override
    public int chooseColumn(InputHandler.Disc[][] board, InputHandler.Disc me)
    {
        boolean obviousThreat;
        int     threatCol, chosenCol;

        List<Integer>     validCols, safeCols, candidateCols;
        InputHandler.Disc opponent;

        opponent      = me.opponent();
        validCols     = findValidCols(board);
        safeCols      = new ArrayList<>();
        threatCol     = -1;

        for (int col : validCols)
        {
            if (isWinningDrop(board, col, me)) return col;          // win the game immediately if possible

            if (isWinningDrop(board, col, opponent))                // check for threats
            {
                obviousThreat = isObviousThreat(board, col, opponent);

                if (obviousThreat)
                {
                    threatCol = col;
                }
                else if ((threatCol == -1) && (_random.nextDouble() >= _missChance))
                {
                    threatCol = col;
                }
            }

            if (!isSuicideDrop(board, col, me, opponent))           // watch out for suicide drops
            {
                safeCols.add(col);
            }
        }

        if (threatCol != -1) return threatCol;                      // block threats

        if (_skillLvl >= _skillMidpoint)                            // look for unblockable forks at high skill lvls
        {
            for (int col : safeCols)
            {
                if (createsDoubleThreat(board, col, validCols, me))
                {
                    recordAffectedWindows(board, col, me, opponent);
                    return col;
                }
            }
        }

        candidateCols = safeCols.isEmpty() ? validCols : safeCols;

        if (_random.nextDouble() < _explorationChance)              // explore (more likely at low skill) or choose best
        {
            chosenCol = candidateCols.get(_random.nextInt(candidateCols.size()));
        }
        else
        {
            chosenCol = selectBestLearnedColumn(board, candidateCols, me, opponent);
        }

        recordAffectedWindows(board, chosenCol, me, opponent);

        return chosenCol;
    }


    // --- LEARNING METHODS ---

    /**
     * Returns the best learned column
     * @param board the current board state
     * @param candidateColumns list of columns to check
     * @param myColor this agent's color
     * @param opponentColor opponent color
     * @return the best column to select
     */
    private int selectBestLearnedColumn(
            InputHandler.Disc[][] board,
            List<Integer> candidateColumns,
            InputHandler.Disc myColor,
            InputHandler.Disc opponentColor)
    {
        int    bestCol,  landingRow;
        double colScore, highestScore;

        bestCol      = candidateColumns.getFirst();
        highestScore = Double.NEGATIVE_INFINITY;

        for (int col : candidateColumns)
        {
            landingRow = findLandingRow(board, col);
            colScore   = evaluateCellWindows(board, landingRow, col, myColor, opponentColor);

            if (colScore > highestScore)
            {
                highestScore = colScore;
                bestCol      = col;
            }
        }

        return bestCol;
    }

    /**
     * updates q-values in brain at end of game.
     * walks backward through every move made during hte game, reducing the reward the further back in time that the
     * move happened.
     */
    public void learnFromOutcome (double reward)
    {
        if (!QLearningBrain.isLearningEnabled() || _moveHx.isEmpty())
        {
            clearMoveHistory();
            return;
        }

        int totalRecords = _moveHx.size();

        for (int recordIdx = (totalRecords - 1); recordIdx >= 0; recordIdx--)   // start at final move & end at first
        {
            WindowMoveRecord record = _moveHx.get(recordIdx);
            double[] qValues        = QLearningBrain.getOrCreateQValues(record.canonicalState());

            // set reward amount based on how far back in time the move was: the most recent moves get the highest
            // reward/punishment, and it reduces by the discount facter the further back in time we go
            int    stepsFromEnd     = totalRecords - recordIdx - 1;
            double discountedReward = reward * Math.pow(QLearningBrain.DISCOUNT_FACTOR, stepsFromEnd);

            // instead of completely overwriting old q values, nudge the value in the correct direction based on the
            // learning rate, so a single win/loss doesn't completely overwrite previous experience
            double oldQ                    = qValues[record.canonicalCol()];
            qValues[record.canonicalCol()] = oldQ + QLearningBrain.LEARNING_RATE * (discountedReward - oldQ);
        }

        clearMoveHistory();
    }

    /**
     * clears the move history
     */
    public void clearMoveHistory()
    {
        _moveHx.clear();
    }


    // --- WINDOW HELPERS ---

    /**
     * evaluates effected cell windows for the target coordinates
     * @param board the current board state
     * @param targetRow the row of the cell to evaluate
     * @param targetCol the col of the cell to evaluate
     * @param myColor this agent's color
     * @param opponentColor the opponent's color
     * @return the average score for that cell across all affectedWindows
     */
    private double evaluateCellWindows(
            InputHandler.Disc[][] board,
            int targetRow,
            int targetCol,
            InputHandler.Disc myColor,
            InputHandler.Disc opponentColor)
    {
        double   qScore, scoreSum, lowestScore, avgScore;
        double[] qVals;
        List<WindowMoveRecord> affectedWindows;

        affectedWindows = findAffectedWindows(board, targetRow, targetCol, myColor, opponentColor);

        if (affectedWindows.isEmpty())
        {
            return 0;
        }

        scoreSum    = 0;
        lowestScore = Double.POSITIVE_INFINITY;

        for (WindowMoveRecord record : affectedWindows)
        {
            qVals     = QLearningBrain.getOrCreateQValues(record.canonicalState);
            qScore    = qVals[record.canonicalCol];

            scoreSum += qScore;

            if (qScore < lowestScore)
            {
                lowestScore = qScore;
            }
        }

        avgScore = scoreSum / affectedWindows.size();

        return (avgScore * _averageScoreWeight) + (lowestScore * _lowestScoreWeight);
    }

    /**
     * Finds windows that would be affected by a disc placement at the specified cell
     * @param board the current board state
     * @param targetRow the cell row
     * @param targetCol the cell col
     * @param myColor this agent's color
     * @param opponentColor opponent's color
     * @return list of affected windows
     */
    private List<WindowMoveRecord> findAffectedWindows(
            InputHandler.Disc[][] board,
            int targetRow,
            int targetCol,
            InputHandler.Disc myColor,
            InputHandler.Disc opponentColor)
    {
        String  rawWindow, mirroredWindow, boundaryTag;
        int     totalRows, totalCols, localCol;
        int     firstStartRow, lastStartRow, firstStartCol, lastStartCol;
        boolean isFloor, isWall;

        List<WindowMoveRecord> affectedWindows = new ArrayList<>();

        totalRows = board.length;
        totalCols = board[0].length;

        firstStartRow = Math.max(0, targetRow - 3);
        lastStartRow  = Math.min(totalRows - 4, targetRow);
        firstStartCol = Math.max(0, targetCol - 3);
        lastStartCol  = Math.min(totalCols - 4, targetCol);

        for (int rowStart = firstStartRow; rowStart <= lastStartRow; rowStart++)
        {
            for (int colStart = firstStartCol; colStart <= lastStartCol; colStart++)
            {
                rawWindow      = buildNormalizedWindow(board, rowStart, colStart, myColor, opponentColor);
                mirroredWindow = mirrorWindowHorizontally(rawWindow);
                localCol       = targetCol - colStart;

                isFloor = ((rowStart + 4) == board.length);
                isWall  = ((colStart == 0) || ((colStart + 4) == board[0].length));

                // B: bottom, M: middle, W: wall, C: center
                boundaryTag = "_" + (isFloor ? 'B' : 'M') + (isWall ? 'W' : 'C');

                if (rawWindow.compareTo(mirroredWindow) <= 0)
                {
                    affectedWindows.add(
                            new WindowMoveRecord(rawWindow + boundaryTag, localCol));
                }
                else
                {
                    affectedWindows.add(
                            new WindowMoveRecord(mirroredWindow + boundaryTag, 3 - localCol));
                }
            }
        }

        return affectedWindows;
    }

    /**
     * converts board of discs to a string representation of the target 4x4 window
     * @param board the current board state
     * @param startRow the row to start at
     * @param startCol the col to start at
     * @param myColor this agent's color
     * @param opponentColor the opponent's color
     * @return a String representing the window state
     */
    private String buildNormalizedWindow(
            InputHandler.Disc[][] board,
            int startRow,
            int startCol,
            InputHandler.Disc myColor,
            InputHandler.Disc opponentColor)
    {
        InputHandler.Disc cell;
        StringBuilder     builder;

        builder = new StringBuilder(16);

        for (int rowOffset = 0; rowOffset < 4; rowOffset++)
        {
            for (int colOffset = 0; colOffset < 4; colOffset++)
            {
                cell = board[startRow + rowOffset][startCol + colOffset];

                if (cell == myColor)
                {
                    builder.append(1);
                }
                else if (cell == opponentColor)
                {
                    builder.append(2);
                }
                else
                {
                    builder.append(0);
                }
            }
        }

        return builder.toString();
    }

    /**
     * Mirrors the specified window
     * @param window string representation of the window
     * @return mirrored string
     */
    private String mirrorWindowHorizontally(String window)
    {
        int           rowStart;
        StringBuilder builder;

        builder = new StringBuilder(16);

        for (int row = 0; row < 4; row++)
        {
            rowStart = row * 4;

            builder.append(window.charAt(rowStart + 3));
            builder.append(window.charAt(rowStart + 2));
            builder.append(window.charAt(rowStart + 1));
            builder.append(window.charAt(rowStart));
        }

        return builder.toString();
    }

    /**
     * records the affected windows in the move hx
     * @param board the current board state
     * @param chosenCol the col chosen
     * @param myColor this agent's color
     * @param opponentColor the opponent's color
     */
    private void recordAffectedWindows(
            InputHandler.Disc[][] board,
            int chosenCol,
            InputHandler.Disc myColor,
            InputHandler.Disc opponentColor)
    {
        _moveHx.addAll(findAffectedWindows(board, findLandingRow(board, chosenCol), chosenCol, myColor, opponentColor));
    }


    // --- BOARD HELPERS ---

    /**
     * finds all the valid columns to drop a disc into (cols that aren't full)
     * @param board the current board state
     * @return a list of valid columns to drop a disc in
     */
    private List<Integer> findValidCols(InputHandler.Disc[][] board)
    {
        List<Integer> validCols = new ArrayList<>();
        int           totalCols = board[0].length;

        for (int colIdx = 0; colIdx < totalCols; colIdx++)
        {
            if (board[0][colIdx] == null)
            {
                validCols.add(colIdx);
            }
        }

        return validCols;
    }

    /**
     * finds the row the disc would land in if dropped in the specified column. Searches from the lowest position in
     * the col towards the top and returns -1 if no solutions were found.
     * @param board the current board state
     * @param colIdx the col to drop in
     * @return the row the disc would land in
     */
    private int findLandingRow(InputHandler.Disc[][] board, int colIdx)
    {
        if (board[0][colIdx] != null) return -1;    // immediately return failure if col is full

        for (int rowIdx = (board.length - 1); rowIdx >= 0; rowIdx--)
        {
            if (board[rowIdx][colIdx] == null)
            {
                return rowIdx;
            }
        }

        return -1;                                  // should never reach this point
    }

    /**
     * determines if the specified drop would win the game by calculating where the drop would land and using
     * InputHandler's isWinningMove method to determine if the move is a winning move
     * @param board the current board state (drop will be added to it temporarily)
     * @param colIdx the col to drop the disc in
     * @param discColor the color of the disc to drop
     * @return true if the drop would result in a move, false otherwise.
     */
    private boolean isWinningDrop(InputHandler.Disc[][] board, int colIdx, InputHandler.Disc discColor)
    {
        int     landingRow;
        boolean won;

        landingRow = findLandingRow(board, colIdx);

        if (landingRow == -1) return false;

        board[landingRow][colIdx] = discColor;
        won                       = InputHandler.isWinningMove(board, landingRow, colIdx);
        board[landingRow][colIdx] = null;

        return won;
    }

    /**
     * Determines if a winning move is obvious or sneaky
     * @param board the current board state
     * @param colIdx the col to drop the disc in
     * @param opponentColor the opponent's color disc
     * @return true if the winning move would be a vertical or horizontal stack, false otherwise
     */
    private boolean isObviousThreat(InputHandler.Disc[][] board, int colIdx, InputHandler.Disc opponentColor)
    {
        int landingRow = findLandingRow(board, colIdx);

        if (landingRow == -1) return false;

        return     hasThreeInDirection(board, landingRow, colIdx, 1, 0,  opponentColor)
                || hasThreeInDirection(board, landingRow, colIdx, 0, -1, opponentColor)
                || hasThreeInDirection(board, landingRow, colIdx, 0, 1,  opponentColor);
    }

    /**
     * Checks for how many immediate wins are created for the next turn. 2 or more is an unblockable fork.
     * @param board the current board state
     * @param colIdx the col to drop in
     * @param validCols list of valid cols to drop in
     * @param color the color to check
     * @return true if unblockable fork found, false otherwise
     */
    private boolean createsDoubleThreat(
            InputHandler.Disc[][] board,
            int colIdx,
            List<Integer> validCols,
            InputHandler.Disc color)
    {
        int landingRow, followingWins;
        InputHandler.Disc temp;

        landingRow = findLandingRow(board, colIdx);

        if (landingRow == -1)
        {
            return false;
        }

        temp = board[landingRow][colIdx];
        board[landingRow][colIdx] = color;

        followingWins = 0;

        for (int col : validCols)
        {
            if (isWinningDrop(board, col, color))
            {
                followingWins++;

                if (followingWins >= 2)
                {
                    break;
                }
            }
        }

        board[landingRow][colIdx] = temp;

        return (followingWins >= 2);
    }

    /**
     * determines if the specified color disc has 3 in the specified direction from the specified coordinates
     * @param board the current board state
     * @param startRow the row to start at
     * @param startCol the col to start at
     * @param rowStep the row direction to step/move/check (1 to move down, 0 to stay in the same row)
     * @param colStep the col direction to step (1 to move right, -1 to move left, 0 to stay in the same col)
     * @param targetColor the color to check for a set of three
     * @return true if there is a set of 3, false otherwise
     */
    private boolean hasThreeInDirection(
            InputHandler.Disc[][] board,
            int startRow,
            int startCol,
            int rowStep,
            int colStep,
            InputHandler.Disc targetColor)
    {
        int totalRows = board.length;
        int totalCols = board[0].length;

        for (int step = 1; step <= 3; step++)
        {
            int checkRow = startRow + (rowStep * step);
            int checkCol = startCol + (colStep * step);

            if ((checkRow < 0) || (checkRow >= totalRows) || (checkCol < 0) || (checkCol >= totalCols))
            {
                return false;
            }

            if (board[checkRow][checkCol] != targetColor)
            {
                return false;
            }
        }

        return true;
    }

    /**
     * checks for suicide drops - when dropping in the col gives the opponent an immediate win the next turn by
     * dropping directly on top of your piece.
     *
     * @param board the current board state
     * @param colIdx the col to drop in
     * @param myColor my disc color
     * @param opponentColor opponent disc color
     * @return true if is suicide drop, false otherwise
     */
    private boolean isSuicideDrop(
            InputHandler.Disc[][] board,
            int colIdx,
            InputHandler.Disc myColor,
            InputHandler.Disc opponentColor)
    {
        int landingRow = findLandingRow(board, colIdx);

        if (landingRow <= 0) return false;

        board[landingRow][colIdx] = myColor;
        boolean opponentWinsAbove = isWinningDrop(board, colIdx, opponentColor);
        board[landingRow][colIdx] = null;

        return opponentWinsAbove;
    }
}
