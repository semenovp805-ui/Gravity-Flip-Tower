#!/bin/sh
# Запуск на компьютере для проверки: ./run-local.sh   (нужен Node.js)
cd "$(dirname "$0")" && rm -rf game && cp -r ../app/src/main/assets game && npm install && npm start
