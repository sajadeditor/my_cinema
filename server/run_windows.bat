@echo off
title CineLAN Server v1.0
python -m venv .venv 2>nul
call .venv\Scripts\activate.bat
pip install -r requirements.txt
python app.py
pause
