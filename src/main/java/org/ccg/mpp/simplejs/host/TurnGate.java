package org.ccg.mpp.simplejs.host;

public interface TurnGate {
    TurnGate NONE = new TurnGate() {
        @Override
        public void beforeTurn() {
        }

        @Override
        public void afterTurn(long instructions) {
        }
    };

    void beforeTurn();

    void afterTurn(long instructions);
}
