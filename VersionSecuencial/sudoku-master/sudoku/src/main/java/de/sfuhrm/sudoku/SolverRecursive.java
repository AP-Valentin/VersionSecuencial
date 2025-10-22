// SolverRecursive.java
package de.sfuhrm.sudoku;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class SolverRecursive {
    private final CachedGameMatrixImpl riddle;
    private final List<GameMatrix> possibleSolutions;
    private final AtomicInteger solutionsFound;
    private final AtomicInteger activeThreads;
    private final int limit;
    private final int maxThreads;
    private final int minFreeCellsForFork; // Granularidad

    public SolverRecursive(GameMatrix solveMe) {
        this(solveMe, 1, Runtime.getRuntime().availableProcessors());
    }

    public SolverRecursive(GameMatrix solveMe, int limit, int maxThreads) {
        this.riddle = new CachedGameMatrixImpl(solveMe.getSchema());
        this.riddle.setAll(solveMe.getArray());
        this.possibleSolutions = Collections.synchronizedList(new ArrayList<>());
        this.solutionsFound = new AtomicInteger(0);
        this.activeThreads = new AtomicInteger(0);
        this.limit = limit;
        this.maxThreads = maxThreads;
        // Granularidad: solo abrir concurrencia si quedan suficientes celdas
        this.minFreeCellsForFork = solveMe.getSchema().getWidth() * 2;
    }

    public List<GameMatrix> solve() {
        int freeCells = riddle.getSchema().getTotalFields() - riddle.getSetCount();
        backtrack(riddle, freeCells);
        return Collections.unmodifiableList(possibleSolutions);
    }

    private void backtrack(CachedGameMatrixImpl currentRiddle, int freeCells) {
        // Caso base: solución encontrada
        if (freeCells == 0) {
            if (solutionsFound.get() < limit) {
                GameMatrix solution = new GameMatrixImpl(currentRiddle.getSchema());
                solution.setAll(currentRiddle.getArray());
                possibleSolutions.add(solution);
                solutionsFound.incrementAndGet();
            }
            return;
        }

        // Si ya encontramos suficientes soluciones, terminar
        if (solutionsFound.get() >= limit) {
            return;
        }

        // Encontrar la celda con menos opciones
        CellIndex minimumCell = new CellIndex();
        GameMatrixImpl.FreeCellResult result = currentRiddle.findLeastFreeCell(minimumCell);

        if (result != GameMatrixImpl.FreeCellResult.FOUND) {
            return; // No hay solución
        }

        int row = minimumCell.row;
        int column = minimumCell.column;
        int freeMask = currentRiddle.getFreeMask(row, column);
        int freeBits = Integer.bitCount(freeMask);

        // Decidir si abrir concurrencia
        boolean shouldFork = freeCells >= minFreeCellsForFork
                && activeThreads.get() < maxThreads
                && freeBits > 1;

        if (shouldFork) {
            // Crear hilos para cada opción
            List<Thread> threads = new ArrayList<>();

            for (int bit = 0; bit < freeBits; bit++) {
                int number = Creator.getSetBitOffset(freeMask, bit);

                // Crear copia del tablero para este hilo
                CachedGameMatrixImpl riddleCopy = currentRiddle.clone();
                CellIndex cellCopy = new CellIndex();
                cellCopy.row = row;
                cellCopy.column = column;

                Thread thread = new Thread(() -> {
                    activeThreads.incrementAndGet();
                    try {
                        riddleCopy.set(row, column, (byte) number);
                        backtrack(riddleCopy, freeCells - 1);
                    } finally {
                        activeThreads.decrementAndGet();
                    }
                });

                threads.add(thread);
                thread.start();
            }

            // Esperar a que terminen todos los hilos
            for (Thread thread : threads) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

        } else {
            // Ejecución secuencial
            for (int bit = 0; bit < freeBits; bit++) {
                if (solutionsFound.get() >= limit) break;

                int number = Creator.getSetBitOffset(freeMask, bit);
                currentRiddle.set(row, column, (byte) number);
                backtrack(currentRiddle, freeCells - 1);
            }
        }

        // Restaurar celda
        currentRiddle.set(row, column, currentRiddle.getSchema().getUnsetValue());
    }
}